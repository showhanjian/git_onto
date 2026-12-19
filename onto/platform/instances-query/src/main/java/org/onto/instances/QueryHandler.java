package org.onto.instances;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.onto.common.*;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * POST /instances：{sparql,operatorId,tokenJti} → {regNo,rows,rowCount}。
 * 流程：令牌解析(G1 身份) → A-14 角色准入(def) → 只读守卫 → rewrite_not_exists
 *   → Ontop 查询 → 审计(result) → 响应。拒绝也写审计(decision=deny)。
 */
class QueryHandler implements HttpHandler {
    private final SparqlHttpClient vkg;
    private final SparqlHttpClient def;
    private final IdentityResolver identity;
    private final AuditWriter audit;
    private final ObjectMapper mapper = new ObjectMapper();
    private static final String A14_ROLES_QUERY =
            "PREFIX pm: <http://example.org/pmg#> PREFIX odrl: <http://www.w3.org/ns/odrl/2/> "
                    + "SELECT DISTINCT ?r WHERE { pm:A-14 pm:hasPolicy ?p . "
                    + "?p odrl:permission [ odrl:assignee ?r ] }";

    QueryHandler(SparqlHttpClient vkg, SparqlHttpClient def, IdentityResolver identity, AuditWriter audit) {
        this.vkg = vkg;
        this.def = def;
        this.identity = identity;
        this.audit = audit;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        long t0 = System.currentTimeMillis();
        String regNo = AuditWriter.newRequestId();
        String sparql = "";
        String user = "", role = "";
        try {
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                throw ApiException.noPermission("method not allowed");
            }
            JsonNode req = mapper.readTree(readBody(ex));
            sparql = req.has("sparql") ? req.get("sparql").asText() : "";
            String operatorId = req.has("operatorId") && !req.get("operatorId").isNull()
                    ? req.get("operatorId").asText() : null;
            String tokenJti = req.has("tokenJti") && !req.get("tokenJti").isNull()
                    ? req.get("tokenJti").asText() : null;

            // 1. 身份解析（角色只从令牌）
            IdentityResolver.Principal p = identity.resolve(tokenJti, operatorId);
            user = p.userId;
            role = p.role;

            // 2. A-14 角色准入（每请求实时读 def，fail-closed）
            Set<String> allowed;
            try {
                JsonNode r = def.query(A14_ROLES_QUERY);
                allowed = new HashSet<>();
                for (JsonNode b : r.path("results").path("bindings")) {
                    String v = b.path("r").path("value").asText();
                    allowed.add(v.substring(v.lastIndexOf('#') + 1));
                }
            } catch (ApiException e) {
                audit.append("result", regNo, user, role, sparql, "deny", "a14_roles_unavailable", 503, 0, elapsed(t0), null);
                throw ApiException.dependencyUnavailable("本体 A-14 许可不可读，拒绝全部查询");
            }
            if (allowed.isEmpty() || !allowed.contains(role)) {
                audit.append("result", regNo, user, role, sparql, "deny", "no_permission", 403, 0, elapsed(t0), null);
                throw ApiException.noPermission("角色 " + role + " 不在 A-14 许可内（" + String.join(",", allowed) + "）");
            }

            // 3. 只读守卫 + rewrite_not_exists
            SparqlGuard.guard(sparql);
            QueryRewriter.Result rewritten = QueryRewriter.rewrite(sparql);

            // 4. Ontop 查询
            JsonNode result = vkg.query(rewritten.query);
            List<Map<String, Object>> rows = SparqlHttpClient.bindings(result);

            // 5. 审计（result / allow）
            audit.append("result", regNo, user, role, sparql, "allow", "", 200,
                    rows.size(), elapsed(t0), null);

            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("regNo", regNo);
            resp.put("rows", rows);
            resp.put("rowCount", rows.size());
            send(ex, 200, resp);
        } catch (ApiException e) {
            try {
                audit.append("result", regNo, user, role, sparql, "deny",
                        e.error().code(), e.httpStatus(), 0, elapsed(t0), null);
            } catch (Exception ignored) {
                // 审计失败不改变拒绝响应
            }
            send(ex, e.httpStatus(), e.payload());
        } catch (Exception e) {
            ApiException ae = ApiException.queryInvalid("请求处理失败: " + e.getMessage());
            send(ex, ae.httpStatus(), ae.payload());
        } finally {
            ex.close();
        }
    }

    private static int elapsed(long t0) {
        return (int) (System.currentTimeMillis() - t0);
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (java.io.InputStream in = ex.getRequestBody()) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void send(HttpExchange ex, int status, Object body) throws IOException {
        byte[] data = JsonEnvelope.toJson(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }
}
