package org.onto.console.web;

import jakarta.servlet.http.HttpServletRequest;
import org.onto.console.query.TtlStore;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** POST /api/v1/reload：显式重载 TTL 内存仓；失败保留旧仓并按 422 返回行列（设计 §6、§5.5）。 */
@RestController
@RequestMapping("/api/v1")
public class ReloadController {

    private final TtlStore store;
    private final WriteRequestGuard guard;

    public ReloadController(TtlStore store, WriteRequestGuard guard) {
        this.store = store;
        this.guard = guard;
    }

    @PostMapping("/reload")
    public Map<String, Object> reload(HttpServletRequest request) {
        guard.verify(request);
        TtlStore.LoadResult result = store.reload();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fingerprint", result.fingerprint());
        body.put("elapsedMs", result.elapsedMs());
        return body;
    }
}
