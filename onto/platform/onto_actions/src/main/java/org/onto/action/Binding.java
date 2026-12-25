package org.onto.action;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.onto.common.TraceContext;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 动作→外部桩绑定（onto/conf/binding.json，CR-T3-01：本体无 grounding，此文件是唯一路由来源）。
 * 转发口径对齐原型 api.forward：请求体按参数白名单映射、Idempotency-Key 取本体幂等键模板、
 * 回执校验 expect_onto（完成类状态必须一致）。
 */
public class Binding {
    public static class Act {
        public String backend, method, path, verb, expectOnto;
    }

    public static class Forward {
        public final Integer http;
        public final JsonNode body;

        Forward(Integer http, JsonNode body) {
            this.http = http;
            this.body = body;
        }
    }

    public static class ReceiptCheck {
        public final boolean good;
        public final String why;
        public final int outCode;

        ReceiptCheck(boolean good, String why, int outCode) {
            this.good = good;
            this.why = why;
            this.outCode = outCode;
        }
    }

    private final Map<String, String> base = new LinkedHashMap<>();
    private final Map<String, Act> acts = new LinkedHashMap<>();
    private final Map<String, List<String>> extra = new LinkedHashMap<>();
    private final ObjectMapper M = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .proxy(new java.net.ProxySelector() {
                @Override
                public List<java.net.Proxy> select(URI uri) {
                    return List.of(java.net.Proxy.NO_PROXY);
                }

                @Override
                public void connectFailed(URI uri, java.net.SocketAddress sa, java.io.IOException ioe) {
                }
            }).build();

    public Binding(Path jsonPath) {
        try {
            JsonNode root = M.readTree(Files.readAllBytes(jsonPath));
            root.path("base").fields().forEachRemaining(e -> base.put(e.getKey(), e.getValue().asText()));
            root.path("actions").fields().forEachRemaining(e -> {
                JsonNode v = e.getValue();
                Act a = new Act();
                a.backend = v.path("backend").asText();
                a.method = v.path("method").asText("POST");
                a.path = v.path("path").asText();
                a.verb = v.path("verb").asText();
                a.expectOnto = v.path("expect_onto").isNull() || v.path("expect_onto").isMissingNode()
                        ? null : v.path("expect_onto").asText();
                acts.put(e.getKey(), a);
            });
            root.path("required_extra").fields().forEachRemaining(e -> {
                List<String> l = new ArrayList<>();
                e.getValue().forEach(x -> l.add(x.asText()));
                extra.put(e.getKey(), l);
            });
        } catch (Exception e) {
            throw new RuntimeException("load binding.json failed: " + e.getMessage(), e);
        }
    }

    public Map<String, String> base() {
        return base;
    }

    public Map<String, List<String>> requiredExtra() {
        return extra;
    }

    public Act action(String actionId) {
        return acts.get(actionId);
    }

    /**
     * 幂等键模板替换 {var} → params[var]。
     * 缺省：{projectId} 未出现在活动参数里（如 A-01 建档后才生成）时取路径中的 project。
     */
    public String idemKey(Spec spec, String actionId, Map<String, Object> params, String project) {
        Spec.Action a = spec.actions.get(actionId);
        String tpl = a == null || a.idemKey == null || a.idemKey.isEmpty() ? "{projectId}" : a.idemKey;
        Matcher m = Pattern.compile("\\{(\\w+)\\}").matcher(tpl);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            Object v = params == null ? null : params.get(m.group(1));
            if (v == null && "projectId".equals(m.group(1))) v = project;
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? "" : String.valueOf(v)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 转发到外部桩，返回 (HTTP 状态, 回执 JSON)。 */
    public Forward forward(Spec spec, String actionId, String project, Map<String, Object> params, TraceContext ctx, String trace, String actor) {
        Act b = acts.get(actionId);
        if (b == null) return null;
        String url = base.get(b.backend) + b.path.replace("{id}", encodePath(project == null ? "" : project));
        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> p = params == null ? Collections.emptyMap() : params;
        // 业务字段白名单透传：业务服务是事实权威源，按自身域取用（签/首付/验收/尾款共用）
        for (String k : new String[]{"projectName", "projectCode", "amount", "date", "trackingInfo",
                "demandDept", "workload", "projectType", "actualMeeting", "stage", "changes"}) {
            Object v = p.get(k);
            if (v != null && !"".equals(v)) body.put(k, v);
        }
        if (p.get("voucherId") != null && !"".equals(p.get("voucherId"))) body.put("docNo", p.get("voucherId"));
        if (p.get("bankRef") != null && !"".equals(p.get("bankRef"))) body.put("bankRef", p.get("bankRef"));
        if ("A-10".equals(actionId)) {
            Object c = p.get("conclusion");
            body.put("conclusion", c == null || "".equals(c) ? "pass" : c);
        }
        if ("A-03".equals(actionId)) {
            Object r = p.get("reason");
            body.put("reason", r == null || "".equals(r) ? "void" : r);
        }
        try {
            String json = M.writeValueAsString(body);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("Idempotency-Key", quote(idemKey(spec, actionId, p, project)))
                    .header("X-Audit-Ref", trace == null ? "" : trace)
                    .header("X-Onto-User-Id", ctx.userId)
                    .header("X-Onto-Session-Id", ctx.sessionId)
                    .header("X-Onto-Trace-Id", ctx.traceId)
                    .header("X-Onto-Operator", actor == null ? "" : actor)
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode node;
            try { node = M.readTree(resp.body() == null || resp.body().isBlank() ? "{}" : resp.body()); }
            catch (Exception e) { node = M.createObjectNode(); }
            return new Forward(resp.statusCode(), node);
        } catch (Exception e) {
            return new Forward(null, M.createObjectNode().put("code", "upstream_unreachable")
                    .put("detail", String.valueOf(e.getMessage()).substring(0,
                            Math.min(120, String.valueOf(e.getMessage()).length()))));
        }
    }

    /** 回执校验：ontoState 必须与 binding 声明的目标态一致（完成类），否则失败。 */
    public ReceiptCheck checkReceipt(String actionId, Forward fw) {
        if (fw == null || fw.http == null) return new ReceiptCheck(false, "外部不可达", 502);
        int http = fw.http;
        JsonNode receipt = fw.body == null ? M.createObjectNode() : fw.body;
        if (http >= 400 && http < 500) {
            String code = receipt.path("code").asText("");
            return new ReceiptCheck(false, code.isEmpty() ? ("upstream_" + http) : code, http);
        }
        if (http >= 500) {
            String code = receipt.path("code").asText("");
            return new ReceiptCheck(false, code.isEmpty() ? ("upstream_" + http) : code, 502);
        }
        Act b = acts.get(actionId);
        String expect = b == null ? null : b.expectOnto;
        if (expect == null || expect.isEmpty()) return new ReceiptCheck(true, null, 200);
        String got = receipt.path("authoritative").path("ontoState").asText("");
        if (!expect.equals(got)) {
            return new ReceiptCheck(false, "回执状态不符：期望 " + expect + "，实际 " + (got.isEmpty() ? "null" : got), 502);
        }
        return new ReceiptCheck(true, null, 200);
    }

    private static String encodePath(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20").replace("%3A", ":");
    }

    private static String quote(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8)
                .replace("+", "%20").replace("%3A", ":");
    }
}
