package org.onto.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.onto.common.TraceContext;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP JSON-RPC 2.0 协议处理（换行分隔，stdio）。
 * 六个工具全部是后端 HTTP 的薄适配，本层不含任何判定。
 */
final class McpProtocol {
    private static final ObjectMapper M = Backend.M;
    static final String T1_BASE = env("T1_BASE", "http://127.0.0.1:7301");
    static final String T2_BASE = env("T2_BASE", "http://127.0.0.1:7302");
    static final String T3_BASE = env("T3_BASE", "http://127.0.0.1:7303");
    private static final String HINT_T1 = "请先启动语义供给服务：onto_context :7301";
    private static final String HINT_T2 = "请先启动实例查询服务：onto_instances :7302";
    private static final String HINT_T3 = "请先启动受控行动服务：onto_actions :7303";

    private final ToolCatalog catalog;

    McpProtocol(ToolCatalog catalog) {
        this.catalog = catalog;
    }

    private static String env(String k, String dflt) {
        String v = System.getenv(k);
        return (v == null || v.isBlank()) ? dflt : v;
    }

    static final class RpcError extends RuntimeException {
        final int code;
        RpcError(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    /** 处理单条 JSON 消息；返回 null 表示通知（无需响应）。 */
    ObjectNode handle(JsonNode msg) {
        JsonNode id = msg.get("id");
        String method = msg.path("method").asText("");
        JsonNode params = msg.path("params");
        if (!params.isObject()) params = M.createObjectNode();
        try {
            if ("initialize".equals(method)) {
                return ok(id, catalog.protocolResultInitialize(params));
            }
            if ("notifications/initialized".equals(method) || "initialized".equals(method)) {
                return null;
            }
            if ("ping".equals(method)) {
                return ok(id, M.createObjectNode());
            }
            if ("tools/list".equals(method)) {
                ObjectNode result = M.createObjectNode();
                result.set("tools", catalog.tools);
                return ok(id, result);
            }
            if ("resources/list".equals(method)) {
                ObjectNode result = M.createObjectNode();
                result.set("resources", M.valueToTree(catalog.resourceListing()));
                return ok(id, result);
            }
            if ("resources/read".equals(method)) {
                String uri = params.hasNonNull("uri") ? params.get("uri").asText() : null;
                String text = uri == null ? null : catalog.readResource(uri);
                if (text == null) throw new RpcError(-32602, "unknown resource uri: " + uri);
                ObjectNode result = M.createObjectNode();
                ArrayNode contents = result.putArray("contents");
                ObjectNode c = contents.addObject();
                c.put("uri", uri);
                c.put("mimeType", "application/sparql-query");
                c.put("text", text);
                return ok(id, result);
            }
            if ("tools/call".equals(method)) {
                String name = params.hasNonNull("name") ? params.get("name").asText() : null;
                JsonNode args = params.path("arguments");
                if (!args.isObject()) args = M.createObjectNode();
                if (name == null || !catalog.toolNames.contains(name)) {
                    throw new RpcError(-32601, "unknown tool: " + name);
                }
                StringBuilder missing = new StringBuilder();
                for (String k : catalog.required.get(name)) {
                    if (!args.hasNonNull(k)) {
                        if (missing.length() > 0) missing.append(", ");
                        missing.append(k);
                    }
                }
                if (missing.length() > 0) {
                    throw new RpcError(-32602, "missing argument(s) for " + name + ": " + missing);
                }
                return ok(id, callTool(name, args));
            }
        } catch (RpcError e) {
            return error(id, e.code, e.getMessage());
        }
        if (id == null || id.isNull()) return null;
        return error(id, -32601, "method not found: " + method);
    }

    /** 供 Spring AI MCP SDK 工具回调直接调用（保持原有请求期 TraceContext 语义）。 */
    public ObjectNode callTool(String name, JsonNode args) {
        if (args != null && args.hasNonNull("userId") && args.hasNonNull("sessionId") && args.hasNonNull("traceId")) {
            Backend.setTrace(TraceContext.from(args));
        } else {
            // 防止上一次调用的三要素在 ThreadLocal 残留、被无三要素调用误用
            Backend.clearTrace();
        }
        try {
        switch (name) {
            case "onto_context": {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("sparql", args.get("sparql").asText());
                Backend.Result r = Backend.post(T1_BASE, "/onto/context", body, HINT_T1);
                return textResult(r.body(), r.isError(), rowsNote(r.body(), "定义库"));
            }
            case "onto_instances": {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("sparql", args.get("sparql").asText());
                body.put("operatorId", textOrNull(args, "operatorId"));
                body.put("tokenJti", textOrNull(args, "tokenJti"));
                Backend.Result r = Backend.post(T2_BASE, "/onto/instances", body, HINT_T2);
                String note = rowsNote(r.body(), "实例库");
                if (r.status() == 403) {
                    note = "该角色无权查实例（登记 " + str(r.body(), "regNo") + " 已留痕）";
                } else if (r.status() == 401 && note == null) {
                    note = "身份无法解析（令牌或操作者不匹配）";
                }
                return textResult(r.body(), r.isError(), note);
            }
            case "onto_actions": {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("operator", operator(args));
                body.put("params", args.has("params") && args.get("params").isObject() ? args.get("params") : M.createObjectNode());
                Backend.Result r = Backend.post(T3_BASE,
                        "/onto/actions/" + enc(args.get("actionId").asText()), body, HINT_T3);
                if (r.status() == 200 && "need_input".equals(str(r.body(), "status"))) {
                    return textResult(r.body(), false,
                            "需要人工：请渲染卡片（" + str(r.body(), "title") + "），用户补入/确认后调 onto_card_submit。");
                }
                String note = r.isError() ? "动作被拒（" + r.status() + "）：" + str(r.body(), "code") : null;
                return textResult(r.body(), r.isError(), note);
            }
            case "onto_card_view": {
                String op = args.get("op").asText();
                if (!"list".equals(op) && !"view".equals(op)) {
                    throw new RpcError(-32602, "onto_card_view: op must be 'list' or 'view'");
                }
                Backend.Result r;
                if ("list".equals(op)) {
                    if (!args.hasNonNull("operatorId")) {
                        throw new RpcError(-32602, "onto_card_view: op=list requires operatorId");
                    }
                    int limit = 20;
                    if (args.hasNonNull("limit")) {
                        limit = args.get("limit").asInt(20);
                        if (limit <= 0) limit = 20;
                        if (limit > 100) limit = 100;
                    }
                    String path = "/onto/cards?state=open&operator="
                            + URLEncoder.encode(args.get("operatorId").asText(), StandardCharsets.UTF_8)
                            + "&limit=" + limit;
                    r = Backend.get(T3_BASE, path, HINT_T3);
                } else {
                    if (!args.hasNonNull("cardId")) {
                        throw new RpcError(-32602, "onto_card_view: op=view requires cardId");
                    }
                    r = Backend.get(T3_BASE, "/onto/cards/" + enc(args.get("cardId").asText()), HINT_T3);
                }
                return textResult(r.body(), r.isError(), null);
            }
            case "onto_card_submit": {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("operator", operator(args));
                body.put("cardId", args.get("cardId").asText());
                body.put("fields", args.has("fields") && args.get("fields").isObject() ? args.get("fields") : M.createObjectNode());
                Backend.Result r = Backend.post(T3_BASE,
                        "/onto/actions/" + enc(args.get("actionId").asText()) + "/card", body, HINT_T3);
                String note = (!r.isError() && "applied".equals(str(r.body(), "status"))) ? "已执行，回执见下。" : null;
                return textResult(r.body(), r.isError(), note);
            }
            case "onto_card_cancel": {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("operator", operator(args));
                body.put("cardId", args.get("cardId").asText());
                body.put("reason", textOrNull(args, "reason"));
                Backend.Result r = Backend.post(T3_BASE,
                        "/onto/actions/" + enc(args.get("actionId").asText()) + "/card/cancel", body, HINT_T3);
                return textResult(r.body(), r.isError(), null);
            }
            default:
                throw new RpcError(-32601, "unknown tool: " + name);
        }
        } finally {
            Backend.clearTrace();
        }
    }

    private static Map<String, Object> operator(JsonNode args) {
        Map<String, Object> op = new LinkedHashMap<>();
        op.put("id", textOrNull(args, "operatorId"));
        op.put("tokenJti", textOrNull(args, "tokenJti"));
        return op;
    }

    private static String textOrNull(JsonNode args, String k) {
        return args.hasNonNull(k) ? args.get(k).asText() : null;
    }

    private static String str(JsonNode obj, String k) {
        if (obj == null || !obj.hasNonNull(k)) return "";
        return obj.get(k).asText();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    /** 行数提示：仅当响应含 rowCount 时生成。 */
    private static String rowsNote(JsonNode obj, String label) {
        if (obj == null || !obj.isObject() || !obj.has("rowCount")) return null;
        StringBuilder sb = new StringBuilder();
        sb.append(label).append("：").append(obj.path("rowCount").asText())
                .append(" 行，").append(obj.path("elapsedMs").asText()).append(" ms");
        if (obj.hasNonNull("regNo")) sb.append("，登记号 ").append(obj.get("regNo").asText());
        return sb.toString();
    }

    /** MCP tools/call 结果：content 文本 + isError；业务拒绝保留服务端 code。 */
    private static ObjectNode textResult(JsonNode obj, boolean isError, String note) {
        String body;
        try {
            body = (obj != null && obj.isTextual()) ? obj.asText()
                    : M.writerWithDefaultPrettyPrinter().writeValueAsString(obj == null ? M.createObjectNode() : obj);
        } catch (Exception e) {
            body = String.valueOf(obj);
        }
        if (note != null) body = note + "\n" + body;
        ObjectNode result = M.createObjectNode();
        ArrayNode content = result.putArray("content");
        ObjectNode c = content.addObject();
        c.put("type", "text");
        c.put("text", body);
        result.put("isError", isError);
        return result;
    }

    private static ObjectNode ok(JsonNode id, JsonNode result) {
        ObjectNode out = M.createObjectNode();
        out.put("jsonrpc", "2.0");
        if (id == null || id.isNull()) out.putNull("id");
        else out.set("id", id);
        out.set("result", result);
        return out;
    }

    private static ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode out = M.createObjectNode();
        out.put("jsonrpc", "2.0");
        if (id == null || id.isNull()) out.putNull("id");
        else out.set("id", id);
        ObjectNode err = out.putObject("error");
        err.put("code", code);
        err.put("message", message == null ? "" : message);
        return out;
    }
}
