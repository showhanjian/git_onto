package org.onto.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.onto.common.ApiException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** POST /labels：{intent, topN?} → {count, hits:[{documentID,score}]}。 */
class LabelHandler implements HttpHandler {
    private final LabelIndex index;
    private final ObjectMapper mapper = new ObjectMapper();

    LabelHandler(LabelIndex index) {
        this.index = index;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                HttpResponder.sendJson(ex, 404, ApiException.noPermission("method not allowed").payload());
                return;
            }
            JsonNode req = mapper.readTree(HttpResponder.readBody(ex));
            String intent = req.has("intent") ? req.get("intent").asText() : null;
            if (intent == null || intent.trim().isEmpty()) {
                throw ApiException.queryInvalid("缺少 intent 参数");
            }
            int topN = req.has("topN") ? Math.max(1, Math.min(20, req.get("topN").asInt())) : 5;
            List<LabelIndex.Hit> hits = index.search(intent, topN);
            List<Map<String, Object>> hitMaps = new ArrayList<>();
            for (LabelIndex.Hit h : hits) hitMaps.add(h.toMap());
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("count", hitMaps.size());
            resp.put("hits", hitMaps);
            HttpResponder.sendJson(ex, 200, resp);
        } catch (ApiException e) {
            HttpResponder.sendError(ex, e);
        } catch (Exception e) {
            HttpResponder.sendError(ex, ApiException.queryInvalid("请求体不是合法 JSON: " + e.getMessage()));
        } finally {
            ex.close();
        }
    }
}
