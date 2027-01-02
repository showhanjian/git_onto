package org.onto.console.profile;

import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 字段描述符（设计 §3.3、§5）：表列、明细、图标签、编辑表单与查询 schema 的唯一来源。
 * 缺省值：cardinality=one，label=key，filterable 由 datatype 与 path 推断。
 */
public record FieldDescriptor(
        String key,
        String path,
        String label,
        String datatype,
        String ref,
        String cardinality,
        String facet,
        boolean filterable
) {
    public static final Set<String> DATATYPES = Set.of(
            "iri", "string", "text", "decimal", "integer", "date", "enum", "ref");
    public static final Set<String> CARDINALITIES = Set.of("one", "many");
    public static final Set<String> FACETS = Set.of("id", "enum", "criterion");

    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-z][A-Za-z0-9]*$");
    private static final Pattern QNAME_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_.-]*:[A-Za-z_][A-Za-z0-9_.-]*$");

    public FieldDescriptor {
        if (datatype == null || datatype.isBlank()) {
            datatype = "@id".equals(path) ? "iri" : "string";
        }
        if (cardinality == null || cardinality.isBlank()) {
            cardinality = "one";
        }
        if (label == null || label.isBlank()) {
            label = key;
        }
        if (facet != null && facet.isBlank()) {
            facet = null;
        }
        if (ref != null && ref.isBlank()) {
            ref = null;
        }
    }

    /** 解析并校验 Profile 中的字段声明；错误定位到 targets[i].fields[j].*。 */
    public static FieldDescriptor parse(Map<String, Object> fm, String fKey) {
        String fieldKey = str(fm.get("key"));
        if (fieldKey == null || !KEY_PATTERN.matcher(fieldKey).matches()) {
            throw invalid(fKey + ".key", "字段 key 须为 camelCase 标识符: " + fieldKey);
        }
        String path = str(fm.get("path"));
        if (path == null || path.isBlank()) {
            throw invalid(fKey + ".path", "字段缺少 path");
        }
        validatePath(path, fKey + ".path");

        String datatype = str(fm.get("datatype"));
        if (datatype != null && !DATATYPES.contains(datatype)) {
            throw invalid(fKey + ".datatype", "不支持的 datatype: " + datatype
                    + "（允许 " + String.join("/", DATATYPES) + "）");
        }
        String cardinality = str(fm.get("cardinality"));
        if (cardinality != null && !CARDINALITIES.contains(cardinality)) {
            throw invalid(fKey + ".cardinality", "不支持的 cardinality: " + cardinality + "（允许 one/many）");
        }
        String facet = str(fm.get("facet"));
        if (facet != null && !FACETS.contains(facet)) {
            throw invalid(fKey + ".facet", "不支持的 facet: " + facet + "（允许 id/enum/criterion）");
        }
        Boolean explicitFilterable = null;
        if (fm.get("filterable") != null) {
            explicitFilterable = boolVal(fm.get("filterable"), fKey + ".filterable");
        }
        String dt = datatype == null ? ("@id".equals(path) ? "iri" : "string") : datatype;
        return new FieldDescriptor(
                fieldKey,
                path,
                str(fm.get("label")),
                dt,
                str(fm.get("ref")),
                cardinality,
                facet,
                explicitFilterable == null ? inferFilterable(dt, path) : explicitFilterable
        );
    }

    /** 默认可筛规则：@id / @type / 反向路径不可筛；其余按 datatype 推断。 */
    public static boolean inferFilterable(String datatype, String path) {
        if (path != null && (path.startsWith("^") || "@id".equals(path) || "@type".equals(path))) {
            return false;
        }
        return switch (datatype == null ? "string" : datatype) {
            case "string", "text", "enum", "decimal", "integer", "date", "iri", "ref" -> true;
            default -> false;
        };
    }

    /** 反向路径与内建标识路径只读，不可进入编辑表单。 */
    public boolean readOnly() {
        return path != null && (path.startsWith("^") || "@id".equals(path) || "@type".equals(path));
    }

    /** 排序能力：文本长字段与反向路径不排序，@id 等内建标识可排序（设计 §4.1）。 */
    public boolean sortable() {
        return !"text".equals(datatype) && !(path != null && path.startsWith("^"));
    }

    /** 自动推断的渲染 facet（显式声明优先）。 */
    public String effectiveFacet() {
        if (facet != null) {
            return facet;
        }
        if ("@id".equals(path)) {
            return "id";
        }
        if ("enum".equals(datatype)) {
            return "enum";
        }
        return null;
    }

    /** 配置页与 discover 使用的完整描述符。 */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("key", key);
        map.put("path", path);
        map.put("label", label);
        map.put("datatype", datatype);
        if (ref != null) {
            map.put("ref", ref);
        }
        map.put("cardinality", cardinality);
        if (facet != null) {
            map.put("facet", facet);
        }
        map.put("filterable", filterable);
        return map;
    }

    /** 查询响应 schema 使用的字段描述符（设计 §4.1）。 */
    public Map<String, Object> toSchemaMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("key", key);
        map.put("label", label);
        map.put("datatype", datatype);
        if (ref != null) {
            map.put("ref", ref);
        }
        map.put("cardinality", cardinality);
        String f = effectiveFacet();
        if (f != null) {
            map.put("facet", f);
        }
        map.put("filterable", filterable);
        map.put("sortable", sortable());
        return map;
    }

    private static void validatePath(String path, String key) {
        if ("@id".equals(path) || "@type".equals(path)) {
            return;
        }
        String p = path.startsWith("^") ? path.substring(1) : path;
        if (p.startsWith("<") && p.endsWith(">") && p.length() > 2) {
            return;
        }
        if (QNAME_PATTERN.matcher(p).matches()) {
            return;
        }
        throw invalid(key, "path 须为 @id / @type / prefix:local / <IRI> / ^pred: " + path);
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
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
        throw invalid(key, key + " 须为布尔值");
    }

    private static ApiException invalid(String key, String message) {
        return new ApiException(ErrorCode.PROFILE_INVALID, message, Map.of("key", key));
    }
}
