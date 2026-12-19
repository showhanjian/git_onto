package org.onto.ext;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 外部桩端点（T3-5a/b）。每域一个实例：
 * GET  /health → 健康检查（T3-8 起统一）
 * GET  /facts/{id} → 权威回执（200/404）
 * POST /{path}/{verb} → upsert + 权威回执（200）
 * 幂等：请求头/体 idempotencyKey 命中已有行则 replayed=true（不重复写）。
 */
class ExtHandler implements HttpHandler {
    private final String domain;
    private final String system;
    private final Map<String, String> stateMap; // state → ontoState
    private final String finalState;
    private final Map<String, String> routes;    // path regex → verb
    private final ExtStore store;
    private final ObjectMapper M = new ObjectMapper();

    ExtHandler(String domain, String system, Map<String, String> stateMap, String finalState,
               Map<String, String> routes, ExtStore store) {
        this.domain = domain;
        this.system = system;
        this.stateMap = stateMap;
        this.finalState = finalState;
        this.routes = routes;
        this.store = store;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            if ("GET".equalsIgnoreCase(ex.getRequestMethod())) {
                if (path.equals("/health")) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("ok", true);
                    m.put("service", "pmg-ext-services");
                    m.put("domain", domain);
                    m.put("system", system);
                    send(ex, 200, m);
                    return;
                }
                Matcher fm = Pattern.compile("^/facts/([^/]+)$").matcher(path);
                if (fm.matches()) {
                    Map<String, Object> row = store.fetch(domain, fm.group(1));
                    if (row == null) {
                        Map<String, Object> err = new LinkedHashMap<>();
                        err.put("status", "rejected");
                        err.put("code", "not_found");
                        err.put("detail", Map.of("projectId", fm.group(1)));
                        send(ex, 404, err);
                    } else {
                        send(ex, 200, ExtStore.receipt(domain, system, fm.group(1), row, true));
                    }
                    return;
                }
                send(ex, 404, Map.of("status", "rejected", "code", "not_found"));
                return;
            }
            if ("POST".equalsIgnoreCase(ex.getRequestMethod())) {
                JsonNode body = M.readTree(readBody(ex));
                for (Map.Entry<String, String> e : routes.entrySet()) {
                    Matcher m = Pattern.compile(e.getKey()).matcher(path);
                    if (!m.matches()) continue;
                    String pid = m.group(1);
                    String verb = e.getValue();
                    handlePost(ex, pid, verb, body);
                    return;
                }
                send(ex, 404, Map.of("status", "rejected", "code", "not_found"));
                return;
            }
            send(ex, 404, Map.of("status", "rejected", "code", "not_found"));
        } catch (Exception e) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("status", "rejected");
            err.put("code", "external_fault");
            err.put("message", String.valueOf(e.getMessage()).substring(0, Math.min(200, String.valueOf(e.getMessage()).length())));
            send(ex, 500, err);
        } finally {
            ex.close();
        }
    }

    private void handlePost(HttpExchange ex, String pid, String verb, JsonNode body) throws IOException {
        String idem = body.has("idempotencyKey") && !body.get("idempotencyKey").isNull()
                ? body.get("idempotencyKey").asText() : null;
        // 幂等重放：按 idem_key 查已有行
        if (idem != null && !idem.isEmpty()) {
            Map<String, Object> existing = store.fetch(domain, pid);
            if (existing != null && idem.equals(existing.get("idemKey"))) {
                send(ex, 200, ExtStore.receipt(domain, system, pid, existing, true));
                return;
            }
        }
        Map<String, Object> prev = store.fetch(domain, pid);
        int ver = prev == null ? 1 : (int) prev.get("version") + 1;
        String state = switch (verb) {
            case "register" -> stateMap.containsKey("draft") ? "draft" : stateMap.containsKey("expecting") ? "expecting" : "pending";
            case "confirm" -> finalState;
            case "void" -> "void";
            default -> prev == null ? "draft" : String.valueOf(prev.get("state"));
        };
        String projectCode = txt(body, "projectCode");
        if (projectCode == null && prev != null) projectCode = (String) prev.get("projectCode");
        Double amount = num(body, "amount");
        if (amount == null && prev != null) amount = (Double) prev.get("amount");
        String date = txt(body, "date");
        if (date == null && prev != null) date = (String) prev.get("date");
        String docNo = txt(body, "docNo");
        if (docNo == null && prev != null) docNo = (String) prev.get("docNo");
        String bankRef = txt(body, "bankRef");
        String conclusion = txt(body, "conclusion");
        if (conclusion == null && prev != null) conclusion = (String) prev.get("conclusion");
        String receipt = "RCPT-" + system.substring(0, Math.min(4, system.length())).toUpperCase()
                + "-" + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + "-" + UUID.randomUUID().toString().substring(0, 6);
        store.upsert(domain, Long.parseLong(pid), projectCode, state,
                stateMap.getOrDefault(state, stateMap.getOrDefault("effective", "")),
                amount, date, docNo, bankRef, conclusion, ver, idem, receipt);
        Map<String, Object> fresh = store.fetch(domain, pid);
        send(ex, 200, ExtStore.receipt(domain, system, pid, fresh, false));
    }

    private static String txt(JsonNode n, String k) {
        if (n == null || !n.has(k) || n.get(k).isNull()) return null;
        return n.get(k).asText();
    }

    private static Double num(JsonNode n, String k) {
        if (n == null || !n.has(k) || n.get(k).isNull() || !n.get(k).isNumber()) return null;
        return n.get(k).asDouble();
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            String s = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            return s.isEmpty() ? "{}" : s;
        }
    }

    private static void send(HttpExchange ex, int status, Object body) throws IOException {
        byte[] data = new ObjectMapper().writeValueAsBytes(body);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }
}
