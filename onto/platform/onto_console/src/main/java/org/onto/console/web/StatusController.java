package org.onto.console.web;

import org.onto.console.query.TtlStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** GET /api/v1/status：文件状态胶囊与加载信息（设计 §6）。 */
@RestController
@RequestMapping("/api/v1")
public class StatusController {

    private final TtlStore store;

    public StatusController(TtlStore store) {
        this.store = store;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return store.status().toMap();
    }
}
