package org.onto.context;

import com.sun.net.httpserver.HttpExchange;
import org.onto.common.ApiException;
import org.onto.common.ErrorCode;
import org.onto.common.JsonEnvelope;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** HTTP 响应工具：统一 UTF-8、错误码映射（禁裸 500）。 */
final class HttpResponder {
    private HttpResponder() {}

    static void sendJson(HttpExchange ex, int status, Object body) throws IOException {
        byte[] data = JsonEnvelope.toJson(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    /** 统一异常映射：ApiException 用其状态码；其余归 500 internal（具名，非裸）。 */
    static void sendError(HttpExchange ex, Throwable t) throws IOException {
        if (t instanceof ApiException) {
            ApiException ae = (ApiException) t;
            sendJson(ex, ae.httpStatus(), ae.payload());
            return;
        }
        ErrorCode ec = ErrorCode.INTERNAL;
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("status", "error");
        m.put("code", ec.code());
        m.put("detail", String.valueOf(t.getMessage()).substring(0, Math.min(200, String.valueOf(t.getMessage()).length())));
        sendJson(ex, 500, m);
    }

    static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
