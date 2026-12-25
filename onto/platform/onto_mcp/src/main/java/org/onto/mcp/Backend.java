package org.onto.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.onto.common.TraceContext;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 后端 HTTP 薄客户端：对本地 T1/T2/T3 服务转发，本层不含任何判定逻辑。 */
final class Backend {
    static final ObjectMapper M = new ObjectMapper();
    private static final int TIMEOUT_MS = 30000;
    private static final ThreadLocal<TraceContext> TRACE = new ThreadLocal<>();

    static void setTrace(TraceContext ctx) { TRACE.set(ctx); }
    static void clearTrace() { TRACE.remove(); }

    private Backend() {}

    /** 转发结果：HTTP 状态码（0 表示不可达）+ 解析后的 JSON。 */
    record Result(int status, JsonNode body) {
        boolean isError() { return status == 0 || status >= 400; }
    }

    static Result post(String base, String path, Object body, String hint) {
        return call(base, path, body == null ? null : toJson(body), hint);
    }

    static Result get(String base, String path, String hint) {
        return call(base, path, null, hint);
    }

    private static String toJson(Object obj) {
        try {
            return M.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static Result call(String base, String path, String body, String hint) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(base + path);
            conn = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            conn.setRequestMethod(body == null ? "GET" : "POST");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");
            TraceContext ctx = TRACE.get();
            if (ctx != null) {
                conn.setRequestProperty(TraceContext.H_USER, ctx.userId);
                conn.setRequestProperty(TraceContext.H_SESSION, ctx.sessionId);
                conn.setRequestProperty(TraceContext.H_TRACE, ctx.traceId);
            }
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            }
            int status = conn.getResponseCode();
            InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String raw = readAll(in);
            JsonNode node = parse(raw, status);
            return new Result(status, node);
        } catch (Exception e) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", "error");
            m.put("code", "service_unreachable");
            m.put("detail", String.valueOf(e.getMessage()).substring(0, Math.min(200, String.valueOf(e.getMessage()).length())));
            m.put("hint", hint == null ? "" : hint);
            return new Result(0, M.valueToTree(m));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static JsonNode parse(String raw, int status) {
        try {
            if (raw == null || raw.isBlank()) return M.createObjectNode();
            return M.readTree(raw);
        } catch (Exception e) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", "rejected");
            m.put("code", "non_json");
            m.put("raw", raw.substring(0, Math.min(300, raw.length())));
            return M.valueToTree(m);
        }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        try (InputStream is = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            return bos.toString(StandardCharsets.UTF_8);
        }
    }
}
