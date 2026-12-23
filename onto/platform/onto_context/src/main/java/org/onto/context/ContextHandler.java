package org.onto.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.onto.common.ApiException;
import org.onto.common.ErrorCode;
import org.onto.common.SparqlGuard;
import org.onto.common.SparqlHttpClient;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** POST /context：{sparql} → {bindings,rowCount,elapsedMs}。 */
class ContextHandler implements HttpHandler {
    private final SparqlHttpClient client;
    private final ObjectMapper mapper = new ObjectMapper();

    ContextHandler(SparqlHttpClient client) {
        this.client = client;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        long t0 = System.currentTimeMillis();
        try {
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                HttpResponder.sendJson(ex, 404, ApiException.noPermission("method not allowed").payload());
                return;
            }
            String body = HttpResponder.readBody(ex);
            JsonNode req = mapper.readTree(body);
            String sparql = req.has("sparql") ? req.get("sparql").asText() : null;
            if (sparql == null || sparql.trim().isEmpty()) {
                throw ApiException.queryInvalid("缺少 sparql 参数");
            }
            // 单条只读 SELECT 守卫（query_empty / query_not_single / query_not_select）
            SparqlGuard.requireSelect(sparql);
            JsonNode result = client.query(sparql);
            List<Map<String, Object>> bindings = SparqlHttpClient.bindings(result);
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("bindings", bindings);
            resp.put("rowCount", bindings.size());
            resp.put("elapsedMs", (int) (System.currentTimeMillis() - t0));
            HttpResponder.sendJson(ex, 200, resp);
        } catch (ApiException e) {
            HttpResponder.sendError(ex, e);
        } catch (Exception e) {
            // JSON 解析错归 400
            HttpResponder.sendError(ex, ApiException.queryInvalid("请求体不是合法 JSON: " + e.getMessage()));
        } finally {
            ex.close();
        }
    }
}
