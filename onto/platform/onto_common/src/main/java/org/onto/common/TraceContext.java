package org.onto.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 宿主带入的三要素跟踪线索：user_id（用户）+ session_id（会话）+ trace_id（会话下交易流水）。
 * 统一从 HTTP 头（X-Onto-User-Id / X-Onto-Session-Id / X-Onto-Trace-Id）或请求体读取，
 * 强制非空（缺失即拒绝，不填占位值）。trace_id 不假设全局唯一，须三元组联合定位一次交易。
 */
public final class TraceContext {
    public static final String H_USER = "X-Onto-User-Id";
    public static final String H_SESSION = "X-Onto-Session-Id";
    public static final String H_TRACE = "X-Onto-Trace-Id";

    public final String userId;
    public final String sessionId;
    public final String traceId;

    public TraceContext(String userId, String sessionId, String traceId) {
        this.userId = userId;
        this.sessionId = sessionId;
        this.traceId = traceId;
    }

    /** 从 HTTP 头解析；缺失时抛 400 param_invalid（fail-closed）。 */
    public static TraceContext from(Headers headers) {
        return require(header(headers, H_USER), header(headers, H_SESSION), header(headers, H_TRACE));
    }

    /** 从 HTTP 头解析，缺失项回退到 JSON 请求体顶层字段 userId/sessionId/traceId。 */
    public static TraceContext from(Headers headers, JsonNode body) {
        return require(
                first(header(headers, H_USER), text(body, "userId")),
                first(header(headers, H_SESSION), text(body, "sessionId")),
                first(header(headers, H_TRACE), text(body, "traceId")));
    }

    /** 从 JSON 参数解析（MCP tools/call）。 */
    public static TraceContext from(JsonNode args) {
        return require(text(args, "userId"), text(args, "sessionId"), text(args, "traceId"));
    }

    public static TraceContext require(String user, String session, String trace) {
        if (isBlank(user) || isBlank(session) || isBlank(trace)) {
            throw ApiException.queryInvalid("缺少宿主三要素（userId / sessionId / traceId），拒绝写入留痕");
        }
        return new TraceContext(user.trim(), session.trim(), trace.trim());
    }

    public Map<String, Object> asMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", userId);
        m.put("sessionId", sessionId);
        m.put("traceId", traceId);
        return m;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String first(String a, String b) {
        return !isBlank(a) ? a : b;
    }

    private static String header(Headers h, String name) {
        if (h == null) return null;
        for (Map.Entry<String, java.util.List<String>> e : h.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)
                    && e.getValue() != null && !e.getValue().isEmpty()) {
                return e.getValue().get(0);
            }
        }
        return null;
    }

    private static String text(JsonNode n, String k) {
        if (n == null || !n.hasNonNull(k)) return null;
        JsonNode v = n.get(k);
        return v.isValueNode() ? v.asText() : null;
    }
}
