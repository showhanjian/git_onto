package org.onto.console.query;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/**
 * 统一只读查询请求包（设计 §4.1）。不提供任意 SPARQL 文本入口。
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record QueryRequest(
        String layer,
        String target,
        String verb,
        String id,
        List<String> select,
        Map<String, Object> where,
        List<OrderBy> orderBy,
        Page page,
        List<String> include,
        Integer plane,
        String focus,
        String inspect,
        String category
) {
    public record OrderBy(String field, String dir) {
    }

    public record Page(Integer from, Integer size) {
    }

    public int pageFrom() {
        return page != null && page.from() != null ? page.from() : 0;
    }

    /** 未指定页大小时由调用方按 Profile 的 view.pageSize 补齐。 */
    public Integer pageSize() {
        return page == null ? null : page.size();
    }

    public boolean hasSelect() {
        return select != null && !select.isEmpty();
    }
}
