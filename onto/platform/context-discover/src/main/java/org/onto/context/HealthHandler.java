package org.onto.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.onto.common.SparqlHttpClient;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** GET /health：服务名/定义库版本/可达性（字段与 svc-t1-health 一致）。 */
class HealthHandler implements HttpHandler {
    private final SparqlHttpClient client;
    private final String defUrl;

    HealthHandler(SparqlHttpClient client, String defUrl) {
        this.client = client;
        this.defUrl = defUrl;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        long t0 = System.currentTimeMillis();
        boolean reachable;
        String version = "unavailable";
        String source = "unavailable";
        try {
            JsonNode r = client.query(
                    "PREFIX owl: <http://www.w3.org/2002/07/owl#> "
                            + "SELECT ?v WHERE { <http://example.org/pmg> owl:versionInfo ?v }");
            JsonNode binds = r.path("results").path("bindings");
            if (binds.isArray() && binds.size() > 0) {
                version = binds.get(0).path("v").path("value").asText();
                source = "owl:versionInfo(fallback)";
            }
            reachable = true;
        } catch (Exception e) {
            reachable = false;
        }
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", reachable);
        resp.put("service", ContextDiscoverApplication.SERVICE);
        resp.put("repository", defUrl);
        resp.put("reachable", reachable);
        resp.put("version", version);
        resp.put("versionSource", source);
        resp.put("note", "owl:versionInfo(fallback)".equals(source)
                ? "无 manifest 元数据，版本取自本体 owl:versionInfo" : null);
        resp.put("elapsedMs", (int) (System.currentTimeMillis() - t0));
        HttpResponder.sendJson(ex, 200, resp);
        ex.close();
    }
}
