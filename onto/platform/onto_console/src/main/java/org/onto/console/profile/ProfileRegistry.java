package org.onto.console.profile;

import org.onto.console.ConsoleProperties;
import org.onto.console.query.TtlStore;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 唯一配置源（设计 §3.2、§3.5、§6.5）：加载 Profile、合成生效配置、与 TTL 对账、配置页读写与热加载。
 */
@Component
public class ProfileRegistry {

    private static final Logger log = LoggerFactory.getLogger(ProfileRegistry.class);

    private final ConsoleProperties properties;
    private final TtlStore store;
    private final Object lock = new Object();

    private volatile ProfileLoader.LoadedProfile loaded;
    private volatile ProfileDefaults.EffectiveProfile effective;
    private volatile List<ProfileDefaults.ConfigItem> configItems;

    public ProfileRegistry(ConsoleProperties properties, TtlStore store) {
        this.properties = properties;
        this.store = store;
        reload();
    }

    /** 重新加载 Profile、合成生效配置并对账；失败保留旧配置。 */
    public void reload() {
        synchronized (lock) {
            ProfileLoader.LoadedProfile next = ProfileLoader.load(properties);
            TtlInspector inspector = TtlInspector.scan(store.repository());
            ProfileDefaults.EffectiveProfile nextEff = ProfileDefaults.compose(next.model(), properties, inspector);
            ProfileConsistency.verify(next.model(), nextEff, inspector);
            this.loaded = next;
            this.effective = nextEff;
            this.configItems = ProfileDefaults.configItems(nextEff, next.explicitKeys());
            for (String warning : next.warnings()) {
                log.warn("Profile 警告: {}", warning);
            }
            log.info("Profile 已加载: path={}, sha256={}, targets={}, editTargets={}",
                    next.path().toAbsolutePath(), next.contentHash(),
                    nextEff.targets().size(), nextEff.editTargets().size());
        }
    }

    public ProfileDefaults.EffectiveProfile effective() {
        return effective;
    }

    public ProfileLoader.LoadedProfile loaded() {
        return loaded;
    }

    public List<Map<String, Object>> configItems() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ProfileDefaults.ConfigItem item : configItems) {
            out.add(item.toMap());
        }
        return out;
    }

    public Map<String, Object> discover() {
        return ProfileDiscover.discover(store, loaded.warnings());
    }

    /** 配置页保存：自检 → 最小改写 → 写盘 → 热加载；失败原文件不变。 */
    public Map<String, Object> updateConfig(Map<String, Object> changes) {
        synchronized (lock) {
            if (changes == null || changes.isEmpty()) {
                throw new ApiException(ErrorCode.BAD_REQUEST, "配置变更不能为空");
            }
            Map<String, Boolean> editable = new LinkedHashMap<>();
            for (ProfileDefaults.ConfigItem item : configItems) {
                editable.put(item.key(), item.editable());
            }
            for (String key : changes.keySet()) {
                if (!editable.containsKey(key)) {
                    throw ApiException.of(ErrorCode.PROFILE_INVALID, "未知配置项: " + key, "key", key);
                }
                if (!Boolean.TRUE.equals(editable.get(key))) {
                    throw ApiException.of(ErrorCode.PROFILE_INVALID, "配置项不可修改: " + key, "key", key);
                }
            }

            Path path = loaded.path();
            String original;
            try {
                original = Files.readString(path, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new ApiException(ErrorCode.PROFILE_INVALID, "Profile 不可读: " + e.getMessage(),
                        Map.of("key", "console.profile"));
            }
            boolean crlf = original.contains("\r\n");

            Map<String, Object> merged = deepCopy(loaded.raw());
            for (Map.Entry<String, Object> change : changes.entrySet()) {
                setKey(merged, change.getKey(), change.getValue());
            }
            pruneEmpty(merged);
            ProfileModel candidate = ProfileLoader.parse(merged, "");
            TtlInspector inspector = TtlInspector.scan(store.repository());
            ProfileDefaults.EffectiveProfile candidateEff =
                    ProfileDefaults.compose(candidate, properties, inspector);
            ProfileConsistency.verify(candidate, candidateEff, inspector);

            String patched = ProfileYamlPatcher.patch(original, changes);
            if (crlf) {
                patched = patched.replace("\r\n", "\n").replace("\n", "\r\n");
            }
            // 补丁自校验：改写后必须可解析且等价
            Map<String, Object> reparsed = ProfileLoader.parseYaml(patched);
            ProfileModel fromPatch = ProfileLoader.parse(reparsed, "");
            if (!candidate.equals(fromPatch)) {
                log.warn("Profile 改写等价校验失败: expected={}, actual={}", candidate, fromPatch);
                throw ApiException.of(ErrorCode.PROFILE_INVALID,
                        "Profile 最小改写结果与预期不一致，已拒绝写盘", "key", changes.keySet().iterator().next());
            }

            try {
                Files.writeString(path, patched, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new ApiException(ErrorCode.PROFILE_INVALID, "Profile 写盘失败: " + e.getMessage(),
                        Map.of("key", "console.profile"));
            }
            try {
                reload();
                if (!candidateEff.sourceSpec().equals(store.spec())) {
                    store.updateSpec(candidateEff.sourceSpec());
                }
            } catch (RuntimeException e) {
                restore(path, original, crlf);
                throw e;
            }
            if (effective.editCommit()) {
                commitProfile(path, changes.keySet());
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ok", true);
            result.put("config", configItems());
            result.put("fingerprint", store.fingerprint());
            return result;
        }
    }

    private void restore(Path path, String original, boolean crlf) {
        try {
            Files.writeString(path, crlf ? original.replace("\n", "\r\n") : original, StandardCharsets.UTF_8);
            reload();
        } catch (Exception e) {
            log.error("恢复 Profile 原文件失败: {}", path, e);
        }
    }

    private void commitProfile(Path path, Set<String> keys) {
        Path root = properties.resolvedRepoRoot();
        String rel = root.relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/');
        String message = "config " + String.join(",", keys);
        try {
            ProcessBuilder add = new ProcessBuilder("git", "add", "--", rel)
                    .directory(root.toFile()).redirectErrorStream(true);
            Process p1 = add.start();
            String out1 = new String(p1.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (p1.waitFor() != 0) {
                throw new IOException(out1);
            }
            ProcessBuilder commit = new ProcessBuilder("git", "commit", "-q", "-m", message, "--", rel)
                    .directory(root.toFile()).redirectErrorStream(true);
            Process p2 = commit.start();
            String out2 = new String(p2.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (p2.waitFor() != 0) {
                throw new IOException(out2);
            }
        } catch (Exception e) {
            throw new ApiException(ErrorCode.GIT_FAILED,
                    "Profile 已写盘，Git 提交失败，请手动提交: " + e.getMessage(),
                    Map.of("file", rel));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopy(Map<String, Object> src) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : src.entrySet()) {
            Object v = e.getValue();
            if (v instanceof Map<?, ?> m) {
                out.put(e.getKey(), deepCopy((Map<String, Object>) m));
            } else if (v instanceof List<?> list) {
                out.put(e.getKey(), new ArrayList<>(list));
            } else {
                out.put(e.getKey(), v);
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void pruneEmpty(Map<String, Object> map) {
        List<String> empty = new ArrayList<>();
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (e.getValue() instanceof Map<?, ?> child) {
                pruneEmpty((Map<String, Object>) child);
                if (((Map<?, ?>) child).isEmpty()) {
                    empty.add(e.getKey());
                }
            }
        }
        for (String key : empty) {
            map.remove(key);
        }
    }

    @SuppressWarnings("unchecked")
    private static void setKey(Map<String, Object> raw, String path, Object value) {
        String[] parts = path.split("\\.");
        Map<String, Object> cur = raw;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = cur.get(parts[i]);
            if (!(next instanceof Map<?, ?>)) {
                next = new LinkedHashMap<String, Object>();
                cur.put(parts[i], next);
            }
            cur = (Map<String, Object>) next;
        }
        if (value == null) {
            cur.remove(parts[parts.length - 1]);
        } else {
            cur.put(parts[parts.length - 1], value);
        }
    }
}
