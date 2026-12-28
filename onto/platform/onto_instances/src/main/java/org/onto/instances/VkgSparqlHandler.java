package org.onto.instances;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.onto.common.ApiException;
import org.onto.common.JsonEnvelope;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * 内嵌 VKG 的 SPARQL 1.1 HTTP 端点（POST /sparql，兼容 GET ?query=）。
 * 替代原独立 Ontop CLI :8080/sparql；上层 SparqlHttpClient(EndpointKind.ONTOP)
 * 保持不变，400/406/500 仍归一为 502 rewrite_unavailable。
 */
class VkgSparqlHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            String body = readBody(ex);
            String sparql = extractQuery(ex.getRequestURI().getRawQuery(), body);
            if (sparql == null || sparql.isBlank()) {
                send(ex, 400, "{\"error\":\"missing query parameter\"}");
                return;
            }
            ObjectNode result = EmbeddedVkg.query(sparql);
            send(ex, 200, result.toString());
        } catch (ApiException e) {
            send(ex, 500, "{\"error\":\"" + e.error().code() + "\",\"detail\":"
                    + JsonEnvelope.toJson(e.detail() == null ? "" : e.detail()) + "}");
        } catch (Exception e) {
            send(ex, 500, "{\"error\":\"rewrite_unavailable\",\"detail\":"
                    + JsonEnvelope.toJson(e.getMessage() == null ? "" : e.getMessage()) + "}");
        } finally {
            ex.close();
        }
    }

    private static String extractQuery(String rawQuery, String body) throws Exception {
        String src = (body != null && body.contains("query=")) ? body : rawQuery;
        if (src == null) return null;
        for (String part : src.split("&")) {
            int i = part.indexOf('=');
            if (i < 0) continue;
            String k = URLDecoder.decode(part.substring(0, i), StandardCharsets.UTF_8);
            if ("query".equals(k)) {
                return URLDecoder.decode(part.substring(i + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void send(HttpExchange ex, int status, String json) throws IOException {
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/sparql-results+json; charset=utf-8");
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }
}
