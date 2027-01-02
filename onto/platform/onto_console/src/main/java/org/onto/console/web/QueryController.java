package org.onto.console.web;

import org.onto.console.query.QueryPlanner;
import org.onto.console.query.QueryRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 统一只读查询入口（设计 §6 接口 1）：POST /api/v1/query。
 * 只读请求无需 X-Console-Intent。
 */
@RestController
@RequestMapping("/api/v1")
public class QueryController {

    private final QueryPlanner planner;

    public QueryController(QueryPlanner planner) {
        this.planner = planner;
    }

    @PostMapping("/query")
    public Map<String, Object> query(@RequestBody QueryRequest request) {
        return planner.execute(request);
    }
}
