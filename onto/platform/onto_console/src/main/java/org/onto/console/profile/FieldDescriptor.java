package org.onto.console.profile;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 字段描述符（设计 §5）：表列、明细、图标签、编辑表单与查询 schema 的唯一来源。
 * 缺省值：cardinality=one，filterable 由 datatype 推断。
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
    public FieldDescriptor {
        if (datatype == null || datatype.isBlank()) {
            datatype = "string";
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

    public static boolean inferFilterable(String datatype, String path) {
        if (path != null && (path.startsWith("^") || "@id".equals(path) || "@type".equals(path))) {
            return false;
        }
        return switch (datatype == null ? "string" : datatype) {
            case "string", "text", "enum", "decimal", "integer", "date", "iri" -> true;
            default -> false;
        };
    }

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
}
