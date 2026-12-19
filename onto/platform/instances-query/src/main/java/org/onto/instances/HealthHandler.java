package org.onto.instances;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.onto.common.JsonEnvelope;
import org.onto.common.SparqlHttpClient;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** GET /health：服务名/双端点/角色声明（字段与 svc-t2-health 一致）。 */
class HealthHandler implements HttpHandler {
    private final SparqlHttpClient def;
    private final String vkgUrl;
    private final String defUrl;
    private static final String A14_ROLES_QUERY =
            "PREFIX pm: <http://example.org/pmg#> PREFIX odrl: <http://www.w3.org/ns/odrl/2/> "
                    + "SELECT DISTINCT ?r WHERE { pm:A-14 pm:hasPolicy ?p . "
                    + "?p odrl:permission [ odrl:assignee ?r ] }";
    private static final String VER_QUERY =
            "PREFIX owl: <http://www.w3.org/2002/07/owl#> SELECT ?v WHERE { <http://example.org/pmg> owl:versionInfo ?v }";

    HealthHandler(SparqlHttpClient def, String vkgUrl, String defUrl) {
        this.def = def;
        this.vkgUrl = vkgUrl;
        this.defUrl = defUrl;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        boolean reachable = true;
        List<String> roles = new ArrayList<>();
        String version = "unavailable";
        try {
            JsonNode rr = def.query(A14_ROLES_QUERY);
            for (JsonNode b : rr.path("results").path("bindings")) {
                String v = b.path("r").path("value").asText();
                roles.add(v.substring(v.lastIndexOf('#') + 1));
            }
            Collections.sort(roles);
            JsonNode vr = def.query(VER_QUERY);
            JsonNode binds = vr.path("results").path("bindings");
            if (binds.isArray() && binds.size() > 0) {
                version = binds.get(0).path("v").path("value").asText();
            }
        } catch (Exception e) {
            reachable = false;
        }
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", reachable);
        resp.put("service", InstancesQueryApplication.SERVICE);
        resp.put("repository", vkgUrl);
        resp.put("defRepository", defUrl);
        resp.put("reachable", reachable);
        resp.put("queryRoles", roles);
        resp.put("ontologyVersion", version);
        byte[] data = JsonEnvelope.toJson(resp).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(200, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
        ex.close();
    }
}
