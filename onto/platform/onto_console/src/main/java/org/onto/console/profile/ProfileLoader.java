package org.onto.console.profile;

import org.onto.console.ConsoleProperties;
import org.onto.console.query.CanonicalNTriples;
import org.onto.console.query.TtlStore;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Profile YAML 加载与静态校验（设计 §3.5、§6.5）。
 *
 * <p>仅 source.file 为唯一必填项；出现 gates / publish / baseline 时警告并忽略。
 * 解析错误统一返回 400 PROFILE_INVALID 并定位到配置键。</p>
 */
public final class ProfileLoader {

    private static final Set<String> IGNORED_BLOCKS = Set.of("gates", "publish", "baseline");
    private static final Set<String> STANDARD_LAYERS = Set.of("L1", "L2", "L3", "L4", "L5", "L6");

    private ProfileLoader() {
    }

    public record LoadedProfile(
            ProfileModel model,
            Map<String, Object> raw,
            Set<String> explicitKeys,
            List<String> warnings,
            Path path,
            String contentHash
    ) {
    }

    public static LoadedProfile load(ConsoleProperties properties) {
        Path path = properties.resolvedProfilePath();
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            throw new ApiException(ErrorCode.PROFILE_INVALID, "Profile 文件不存在或不可读: " + path,
                    Map.of("key", "console.profile"));
        }
        String bytes;
        try {
            bytes = Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ApiException(ErrorCode.PROFILE_INVALID, "Profile 不可读: " + e.getMessage(),
                    Map.of("key", "console.profile"));
        }
        Map<String, Object> raw = parseYaml(bytes);
        ProfileModel model = parse(raw, CanonicalNTriples.sha256(bytes.getBytes(StandardCharsets.UTF_8)));
        List<String> warnings = new ArrayList<>();
        for (String block : IGNORED_BLOCKS) {
            if (raw.containsKey(block)) {
                warnings.add("忽略本期不识别的流程控制块: " + block);
            }
        }
        return new LoadedProfile(model, raw, explicitKeys(raw), warnings, path, model.contentHash());
    }

    /** 供 T2 引导解析 TTL 源规格，避免重复实现 YAML 读取。 */
    public static TtlStore.TtlSourceSpec loadSpec(ConsoleProperties properties) {
        LoadedProfile loaded = load(properties);
        ProfileModel.SourceModel source = loaded.model().source();
        List<String> declared = new ArrayList<>();
        if (source != null && source.file() != null && !source.file().isBlank()) {
            declared.add(source.file());
        }
        if (source != null && source.files() != null) {
            for (String f : source.files()) {
                if (f != null && !f.isBlank()) {
                    declared.add(f);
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
        String name = loaded.model().name();
        if (name == null || name.isBlank()) {
            String fileName = loaded.path().getFileName().toString();
            name = fileName.endsWith(".profile.yaml")
                    ? fileName.substring(0, fileName.length() - ".profile.yaml".length())
                    : fileName;
        }
        boolean strict = loaded.model().read() == null || loaded.model().read().strict() == null
                || loaded.model().read().strict();
        return new TtlStore.TtlSourceSpec(files, name, strict);
    }

    public static Map<String, Object> parseYaml(String text) {
        try (BufferedReader reader = new BufferedReader(new java.io.StringReader(text))) {
            Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(reader);
            if (loaded == null) {
                return new LinkedHashMap<>();
            }
            if (!(loaded instanceof Map<?, ?> map)) {
                throw new ApiException(ErrorCode.PROFILE_INVALID, "Profile 顶层须为 YAML 映射",
                        Map.of("key", "profile"));
            }
            return toStringKeyMap(map, "profile");
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(ErrorCode.PROFILE_INVALID, "Profile YAML 解析失败: " + e.getMessage(),
                    Map.of("key", "profile"));
        }
    }

    public static ProfileModel parse(Map<String, Object> raw, String contentHash) {
        String name = str(raw.get("profile"));
        int version = intVal(raw.get("version"), 1, "version");

        Map<String, Object> ns = map(raw.get("namespace"), "namespace");
        String iriBase = str(ns.get("iriBase"));
        Map<String, String> prefixes = strMap(ns.get("prefixes"), "namespace.prefixes");

        Map<String, Object> rawLayers = map(raw.get("layers"), "layers");
        Map<String, ProfileModel.LayerDef> layers = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : rawLayers.entrySet()) {
            String layerKey = entry.getKey();
            if (!STANDARD_LAYERS.contains(layerKey)) {
                throw mismatch("layers." + layerKey, "未知层键: " + layerKey + "（仅允许 L1–L6）");
            }
            Map<String, Object> def = map(entry.getValue(), "layers." + layerKey);
            layers.put(layerKey, new ProfileModel.LayerDef(
                    str(def.get("key")), str(def.get("name")), str(def.get("role"))));
        }

        List<TargetDef> targets = parseTargets(raw.get("targets"));
        ProfileModel.GraphModel graph = parseGraph(raw.get("graph"));
        ProfileModel.ReadModel read = parseRead(raw.get("read"));
        ProfileModel.QueriesModel queries = parseQueries(raw.get("queries"));
        ProfileModel.SourceModel source = parseSource(raw.get("source"));
        ProfileModel.EditModel edit = parseEdit(raw.get("edit"));
        ProfileModel.ViewModel view = parseView(raw.get("view"));

        return new ProfileModel(name, version, iriBase, prefixes, layers, targets, graph, read,
                queries, source, edit, view, List.of(), contentHash);
    }

    private static List<TargetDef> parseTargets(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> list)) {
            throw mismatch("targets", "targets 须为列表");
        }
        List<TargetDef> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            String key = "targets[" + i + "]";
            Map<String, Object> m = map(list.get(i), key);
            String targetKey = str(m.get("key"));
            if (targetKey == null || targetKey.isBlank()) {
                throw mismatch(key + ".key", "target 缺少 key");
            }
            String layer = str(m.get("layer"));
            if (layer != null && !STANDARD_LAYERS.contains(layer)) {
                throw mismatch(key + ".layer", "未知层键: " + layer);
            }
            List<FieldDescriptor> fields = new ArrayList<>();
            if (m.get("fields") != null) {
                if (!(m.get("fields") instanceof List<?> fList)) {
                    throw mismatch(key + ".fields", "fields 须为列表");
                }
                for (int j = 0; j < fList.size(); j++) {
                    String fKey = key + ".fields[" + j + "]";
                    Map<String, Object> fm = map(fList.get(j), fKey);
                    String fieldKey = str(fm.get("key"));
                    String path = str(fm.get("path"));
                    if (fieldKey == null || path == null) {
                        throw mismatch(fKey, "字段缺少 key 或 path");
                    }
                    String datatype = str(fm.get("datatype"));
                    Boolean filterable = fm.get("filterable") == null
                            ? null : boolVal(fm.get("filterable"), fKey + ".filterable");
                    fields.add(new FieldDescriptor(
                            fieldKey,
                            path,
                            str(fm.get("label")),
                            datatype,
                            str(fm.get("ref")),
                            str(fm.get("cardinality")),
                            str(fm.get("facet")),
                            filterable == null ? FieldDescriptor.inferFilterable(datatype, path) : filterable
                    ));
                }
            }
            out.add(new TargetDef(targetKey, layer, str(m.get("type")), str(m.get("labelProperty")),
                    fields, strList(m.get("relations"), key + ".relations")));
        }
        return out;
    }

    private static ProfileModel.GraphModel parseGraph(Object value) {
        if (value == null) {
            return null;
        }
        Map<String, Object> g = map(value, "graph");
        if (g.isEmpty()) {
            return null;
        }
        ProfileModel.Plane1 plane1 = null;
        if (g.get("plane1") != null) {
            Map<String, Object> p = map(g.get("plane1"), "graph.plane1");
            ProfileModel.OccurredAction occurred = null;
            if (p.get("occurredAction") != null) {
                Map<String, Object> oa = map(p.get("occurredAction"), "graph.plane1.occurredAction");
                occurred = new ProfileModel.OccurredAction(
                        str(oa.get("target")), str(oa.get("onFact")), str(oa.get("ofAction")));
            }
            plane1 = new ProfileModel.Plane1(
                    strList(p.get("factRelations"), "graph.plane1.factRelations"), occurred);
        }
        List<ProfileModel.CategoryDef> categories = null;
        if (g.get("categories") != null) {
            if (!(g.get("categories") instanceof List<?> list)) {
                throw mismatch("graph.categories", "graph.categories 须为列表");
            }
            categories = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) {
                String key = "graph.categories[" + i + "]";
                Map<String, Object> c = map(list.get(i), key);
                categories.add(new ProfileModel.CategoryDef(
                        str(c.get("key")), str(c.get("label")), str(c.get("sourceLayer")),
                        str(c.get("target")), strList(c.get("via"), key + ".via")));
            }
        }
        ProfileModel.Plane3 plane3 = null;
        if (g.get("plane3") != null) {
            Map<String, Object> p = map(g.get("plane3"), "graph.plane3");
            plane3 = new ProfileModel.Plane3(
                    p.get("itemsPerCategory") == null ? null : intVal(p.get("itemsPerCategory"), "graph.plane3.itemsPerCategory"),
                    str(p.get("paramsExpand")));
        }
        ProfileModel.Budget budget = null;
        if (g.get("budget") != null) {
            Map<String, Object> b = map(g.get("budget"), "graph.budget");
            budget = new ProfileModel.Budget(
                    b.get("factHops") == null ? null : intVal(b.get("factHops"), "graph.budget.factHops"),
                    b.get("fanout") == null ? null : intVal(b.get("fanout"), "graph.budget.fanout"),
                    b.get("nodes") == null ? null : intVal(b.get("nodes"), "graph.budget.nodes"));
        }
        return new ProfileModel.GraphModel(plane1, categories, plane3, budget);
    }

    private static ProfileModel.ReadModel parseRead(Object value) {
        if (value == null) {
            return null;
        }
        Map<String, Object> r = map(value, "read");
        if (r.isEmpty()) {
            return null;
        }
        String source = str(r.get("source"));
        if (source != null && !"ttl".equals(source)) {
            throw mismatch("read.source", "read.source 仅允许 ttl");
        }
        return new ProfileModel.ReadModel(source, str(r.get("format")),
                r.get("strict") == null ? null : boolVal(r.get("strict"), "read.strict"));
    }

    private static ProfileModel.QueriesModel parseQueries(Object value) {
        if (value == null) {
            return null;
        }
        Map<String, Object> q = map(value, "queries");
        if (q.isEmpty()) {
            return null;
        }
        return new ProfileModel.QueriesModel(str(q.get("templatesDir")),
                q.get("whitelistOnly") == null ? null : boolVal(q.get("whitelistOnly"), "queries.whitelistOnly"),
                map(q.get("standard"), "queries.standard"));
    }

    private static ProfileModel.SourceModel parseSource(Object value) {
        if (value == null) {
            return null;
        }
        Map<String, Object> s = map(value, "source");
        if (s.isEmpty()) {
            return null;
        }
        return new ProfileModel.SourceModel(str(s.get("adapter")), str(s.get("file")),
                strList(s.get("files"), "source.files"), strList(s.get("sections"), "source.sections"));
    }

    private static ProfileModel.EditModel parseEdit(Object value) {
        if (value == null) {
            return null;
        }
        Map<String, Object> e = map(value, "edit");
        if (e.isEmpty()) {
            return null;
        }
        return new ProfileModel.EditModel(
                strList(e.get("targets"), "edit.targets"),
                e.get("commit") == null ? null : boolVal(e.get("commit"), "edit.commit"));
    }

    private static ProfileModel.ViewModel parseView(Object value) {
        if (value == null) {
            return null;
        }
        Map<String, Object> v = map(value, "view");
        if (v.isEmpty()) {
            return null;
        }
        Map<String, Object> home = map(v.get("home"), "view.home");
        return new ProfileModel.ViewModel(str(home.get("layer")), str(home.get("target")),
                v.get("pageSize") == null ? null : intVal(v.get("pageSize"), "view.pageSize"));
    }

    /** 收集已显式声明的配置键路径，供来源标注（default / derived / explicit）。 */
    public static Set<String> explicitKeys(Map<String, Object> raw) {
        Set<String> keys = new HashSet<>();
        for (String top : List.of("read", "namespace", "layers", "graph", "queries", "source", "edit", "view")) {
            Map<String, Object> block = map(raw.get(top), top);
            for (String k : block.keySet()) {
                keys.add(top + "." + k);
                if ("plane1".equals(k) || "plane3".equals(k) || "budget".equals(k)) {
                    Map<String, Object> sub = map(block.get(k), top + "." + k);
                    for (String sk : sub.keySet()) {
                        keys.add(top + "." + k + "." + sk);
                    }
                }
                if ("home".equals(k)) {
                    Map<String, Object> sub = map(block.get(k), top + "." + k);
                    for (String sk : sub.keySet()) {
                        keys.add(top + "." + k + "." + sk);
                    }
                }
            }
        }
        if (raw.containsKey("targets")) {
            keys.add("targets");
        }
        return keys;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toStringKeyMap(Map<?, ?> map, String key) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String k = String.valueOf(e.getKey());
            Object v = e.getValue();
            if (v instanceof Map<?, ?> child) {
                out.put(k, toStringKeyMap(child, key + "." + k));
            } else if (v instanceof List<?> list) {
                List<Object> items = new ArrayList<>();
                for (int i = 0; i < list.size(); i++) {
                    Object item = list.get(i);
                    if (item instanceof Map<?, ?> cm) {
                        items.add(toStringKeyMap(cm, key + "." + k + "[" + i + "]"));
                    } else if (item instanceof List<?> cl) {
                        items.add(cl);
                    } else {
                        items.add(item);
                    }
                }
                out.put(k, items);
            } else {
                out.put(k, v);
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value, String key) {
        if (value == null) {
            return new LinkedHashMap<>();
        }
        if (!(value instanceof Map<?, ?> m)) {
            throw mismatch(key, key + " 须为 YAML 映射");
        }
        return (Map<String, Object>) m;
    }

    private static Map<String, String> strMap(Object value, String key) {
        if (value == null) {
            return null;
        }
        Map<String, Object> m = map(value, key);
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (e.getValue() != null) {
                out.put(e.getKey(), String.valueOf(e.getValue()));
            }
        }
        return out;
    }

    private static List<String> strList(Object value, String key) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> list)) {
            throw mismatch(key, key + " 须为列表");
        }
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (item != null) {
                out.add(String.valueOf(item));
            }
        }
        return out;
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int intVal(Object value, String key) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception e) {
            throw mismatch(key, key + " 须为整数");
        }
    }

    private static int intVal(Object value, int fallback, String key) {
        return value == null ? fallback : intVal(value, key);
    }

    private static boolean boolVal(Object value, String key) {
        if (value instanceof Boolean b) {
            return b;
        }
        if ("true".equalsIgnoreCase(String.valueOf(value))) {
            return true;
        }
        if ("false".equalsIgnoreCase(String.valueOf(value))) {
            return false;
        }
        throw mismatch(key, key + " 须为布尔值");
    }

    private static ApiException mismatch(String key, String message) {
        return new ApiException(ErrorCode.PROFILE_INVALID, message, Map.of("key", key));
    }
}
