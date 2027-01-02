package org.onto.console.query;

import org.onto.console.ConsoleProperties;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.yaml.snakeyaml.Yaml;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * T2 启动引导：读取 Profile 的 {@code source.file}（唯一必填项）与 {@code read.strict}，
 * 构造 {@link TtlStore} 并立即加载。T3 接入 {@code ProfileRegistry} 后由 Registry 驱动源规格。
 *
 * <p>不引入任何 SPARQL 端点或数据库客户端配置。</p>
 */
@Configuration
public class TtlStoreBootstrap {

    @Bean(destroyMethod = "close")
    public TtlStore ttlStore(ConsoleProperties properties) {
        TtlStore.TtlSourceSpec spec = resolveSpec(properties);
        TtlStore store = new TtlStore(spec, properties);
        store.load();
        if (properties.isReloadOnChange()) {
            store.startWatching();
        }
        return store;
    }

    static TtlStore.TtlSourceSpec resolveSpec(ConsoleProperties properties) {
        Path profilePath = properties.resolvedProfilePath();
        if (!Files.isRegularFile(profilePath)) {
            throw new ApiException(ErrorCode.PROFILE_INVALID, "Profile 文件不存在: " + profilePath,
                    Map.of("key", "console.profile"));
        }
        Map<?, ?> root;
        try (BufferedReader reader = Files.newBufferedReader(profilePath, StandardCharsets.UTF_8)) {
            Object loaded = new Yaml().load(reader);
            if (!(loaded instanceof Map<?, ?> m)) {
                throw new ApiException(ErrorCode.PROFILE_INVALID, "Profile 顶层须为 YAML 映射",
                        Map.of("key", "profile"));
            }
            root = m;
        } catch (IOException e) {
            throw new ApiException(ErrorCode.PROFILE_INVALID, "Profile 不可读: " + e.getMessage(),
                    Map.of("key", "console.profile"));
        }

        Map<?, ?> read = asMap(root.get("read"));
        Object sourceMode = read.get("source");
        if (sourceMode != null && !"ttl".equals(String.valueOf(sourceMode))) {
            throw new ApiException(ErrorCode.PROFILE_INVALID, "read.source 仅允许 ttl",
                    Map.of("key", "read.source"));
        }
        boolean strict = read.get("strict") == null || Boolean.parseBoolean(String.valueOf(read.get("strict")));

        Map<?, ?> source = asMap(root.get("source"));
        List<String> declared = new ArrayList<>();
        if (source.get("file") != null) {
            declared.add(String.valueOf(source.get("file")));
        }
        if (source.get("files") instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    declared.add(String.valueOf(item));
                }
            }
        }
        if (declared.isEmpty()) {
            throw new ApiException(ErrorCode.PROFILE_INVALID, "Profile 缺少唯一必填项 source.file",
                    Map.of("key", "source.file"));
        }

        Path sourceRoot = properties.resolvedSourceRoot();
        List<Path> files = new ArrayList<>();
        for (String rel : declared) {
            Path p = Path.of(rel);
            files.add((p.isAbsolute() ? p : sourceRoot.resolve(p)).normalize());
        }
        String profileName = asText(root.get("profile"));
        if (profileName == null || profileName.isBlank()) {
            String name = profilePath.getFileName().toString();
            profileName = name.endsWith(".profile.yaml")
                    ? name.substring(0, name.length() - ".profile.yaml".length())
                    : name;
        }
        return new TtlStore.TtlSourceSpec(files, profileName, strict);
    }

    private static Map<?, ?> asMap(Object value) {
        return value instanceof Map<?, ?> m ? m : Map.of();
    }

    private static String asText(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
