package org.onto.console.query;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一只读查询响应包（设计 §4.1、§5 响应不变式）。
 *
 * <p>固定结构：schema / rows / total / meta；describe 另附 catalog（层目录与启用标记）。
 * rows 为 [] 而非 null；rows 键集合严格等于 schema.fields[].key。</p>
 */
public record QueryResponse(
        Map<String, Object> schema,
        List<Map<String, Object>> rows,
        long total,
        Map<String, Object> meta,
        boolean truncated,
        Map<String, Object> catalog
) {
    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schema", schema);
        out.put("rows", rows == null ? List.of() : rows);
        out.put("total", total);
        out.put("meta", meta);
        if (catalog != null) {
            out.put("catalog", catalog);
        }
        return out;
    }
}
