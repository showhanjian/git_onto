package org.onto.action;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.onto.common.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * action-control 全部端点（T3-4a~f）。
 * GET  /health | /pmg/kinetic/v1/actions | /pmg/kinetic/v1/cards | /cards/{id} | /log/{id}
 * POST /pmg/kinetic/v1/actions/{id} | /{id}/card | /{id}/card/cancel | /authcodes
 * 角色只从令牌解析；G1/G2/G3 判权；卡片状态机 1062 幂等；binding 转发。
 */
class ActionHandler implements HttpHandler {
    private final ActionSpec spec;
    private final Gate gate;
    private final ShapeGate shapes;
    private final IdentityResolver identity;
    private final CardStore cards;
    private final Binding binding;
    private final ObjectMapper M = new ObjectMapper();
    private static final Pattern RE_ACTION = Pattern.compile("^/pmg/kinetic/v1/actions/(A-\\d\\d)$");
    private static final Pattern RE_CARD = Pattern.compile("^/pmg/kinetic/v1/actions/(A-\\d\\d)/card$");
    private static final Pattern RE_CANCEL = Pattern.compile("^/pmg/kinetic/v1/actions/(A-\\d\\d)/card/cancel$");
    private static final Pattern RE_CARD_VIEW = Pattern.compile("^/pmg/kinetic/v1/cards/([A-Za-z0-9]+)$");
    private static final Pattern RE_LOG = Pattern.compile("^/log/([A-Za-z0-9]+)$");
    // 一次性授权码（A-03 duty）：内存态，签发后消费一次
    private final Set<String> authCodes = Collections.synchronizedSet(new HashSet<>());

    ActionHandler(ActionSpec spec, Gate gate, ShapeGate shapes, IdentityResolver identity,
                  CardStore cards, Binding binding) {
        this.spec = spec;
        this.gate = gate;
        this.shapes = shapes;
        this.identity = identity;
        this.cards = cards;
        this.binding = binding;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if ("GET".equalsIgnoreCase(method)) {
                handleGet(ex, path);
            } else if ("POST".equalsIgnoreCase(method)) {
                handlePost(ex, path);
            } else {
                send(ex, 404, ApiException.noPermission("method not allowed").payload());
            }
        } catch (ApiException e) {
            send(ex, e.httpStatus(), e.payload());
        } catch (Exception e) {
            send(ex, 400, ApiException.queryInvalid("请求处理失败: " + e.getMessage()).payload());
        } finally {
            ex.close();
        }
    }

    private void handleGet(HttpExchange ex, String path) throws IOException {
        if (path.equals("/health")) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.put("actions", spec.count());
            m.put("service", ActionControlApplication.SERVICE);
            send(ex, 200, m);
            return;
        }
        if (path.equals("/pmg/kinetic/v1/actions")) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("actions", spec.catalog());
            send(ex, 200, m);
            return;
        }
        if (path.equals("/pmg/kinetic/v1/cards")) {
            String actor = queryParam(ex, "operator");
            String state = queryParam(ex, "state");
            List<Map<String, Object>> list = cards.cards(actor, state);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("count", list.size());
            m.put("state", state == null ? "all" : state);
            m.put("cards", list);
            send(ex, 200, m);
            return;
        }
        Matcher cm = RE_CARD_VIEW.matcher(path);
        if (cm.matches()) {
            Map<String, Object> info = cards.cardInfo(cm.group(1));
            if (info == null) {
                send(ex, 404, ApiException.noPermission("card not found").payload());
                return;
            }
            info.put("state", cards.cardState(cm.group(1)));
            send(ex, 200, info);
            return;
        }
        Matcher lm = RE_LOG.matcher(path);
        if (lm.matches()) {
            send(ex, 200, queryLog(lm.group(1)));
            return;
        }
        send(ex, 404, ApiException.noPermission("not_found").payload());
    }

    private void handlePost(HttpExchange ex, String path) throws IOException {
        JsonNode req = M.readTree(readBody(ex));
        if (path.equals("/pmg/kinetic/v1/authcodes")) {
            issueAuthCode(ex, req);
            return;
        }
        Matcher cancel = RE_CANCEL.matcher(path);
        if (cancel.matches()) {
            cancelCard(ex, req, cancel.group(1));
            return;
        }
        Matcher card = RE_CARD.matcher(path);
        if (card.matches()) {
            execute(ex, req, card.group(1), true);
            return;
        }
        Matcher act = RE_ACTION.matcher(path);
        if (act.matches()) {
            execute(ex, req, act.group(1), false);
            return;
        }
        send(ex, 404, ApiException.noPermission("not_found").payload());
    }

    /** 首发/回填统一执行路径。 */
    private void execute(HttpExchange ex, JsonNode req, String actionId, boolean fromCard) throws IOException {
        String tokenJti = principalToken(req);
        String operatorId = principalId(req);
        IdentityResolver.Principal p = identity.resolve(tokenJti, operatorId);
        ActionSpec.Action a = spec.get(actionId);
        if (a == null) {
            send(ex, 404, ApiException.noPermission("unknown_action").payload());
            return;
        }
        // 角色判定：令牌角色（单角色）+ 授权码
        List<String> roles = new ArrayList<>();
        roles.add(p.role);
        boolean authCodeOk = txt(req, "authCode") != null && authCodes.remove(txt(req, "authCode"));
        Gate.AuthResult auth = Gate.authorize(a, roles, authCodeOk);
        if (!auth.ok) {
            int status = auth.code.equals("unknown_action") ? 404 : 403;
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("status", "rejected");
            err.put("code", auth.code);
            err.put("detail", auth.detail);
            send(ex, status, err);
            return;
        }

        // 参数：回填时读 fields（回执卡）并合并卡片已存参数
        Map<String, Object> params = new LinkedHashMap<>();
        JsonNode pj = fromCard && req.has("fields") ? req.get("fields") : req.get("params");
        if (pj != null && pj.isObject()) {
            pj.fields().forEachRemaining(e -> {
                if (!"_confirm".equals(e.getKey())) {
                    params.put(e.getKey(), M.convertValue(e.getValue(), Object.class));
                }
            });
        }
        String cardId = txt(req, "cardId");
        String projectId = txt(req, "projectId");
        if (fromCard && cardId != null) {
            Map<String, Object> info = cards.cardInfo(cardId);
            if (info == null || !"open".equals(cards.cardState(cardId))) {
                Map<String, Object> err = new LinkedHashMap<>();
                err.put("status", "rejected");
                err.put("code", "card_invalid");
                err.put("detail", "卡片不存在或不可用");
                send(ex, 400, err);
                return;
            }
            Object cp = info.get("payload");
            if (cp instanceof Map) {
                Object saved = ((Map<?, ?>) cp).get("params");
                if (saved instanceof Map) {
                    Map<?, ?> sm = (Map<?, ?>) saved;
                    for (Map.Entry<?, ?> e : sm.entrySet()) params.putIfAbsent(String.valueOf(e.getKey()), e.getValue());
                }
            }
            if (projectId == null && info.get("projectId") != null) projectId = String.valueOf(info.get("projectId"));
        }

        // G2 参数校验
        Gate.ValidateResult v = gate.validate(a, params, binding.requiredExtra(a));
        if (!v.ok && v.needInput) {
            // 出卡：缺参数
            if (cardId == null) {
                cardId = CardStore.newCardId();
                String trace = UUID.randomUUID().toString().replace("-", "");
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("params", v.accepted);
                payload.put("missing", v.missing);
                cards.issue(trace, cardId, p.userId, actionId, projectId, payload);
            }
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("status", "need_input");
            resp.put("cardId", cardId);
            resp.put("missing", v.missing);
            send(ex, 200, resp);
            return;
        }
        if (!v.ok && "param_invalid".equals(v.code)) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("status", "rejected");
            err.put("code", "param_invalid");
            err.put("detail", "参数值非法");
            err.put("invalid", v.invalid);
            send(ex, 400, err);
            return;
        }

        // G3 前置条件（形状）
        ShapeGate.Result pre = shapes.precondition(a, projectId);
        if (!pre.ok) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("status", "rejected");
            err.put("code", "guard_unmet");
            err.put("detail", "前置条件未满足");
            err.put("failures", pre.failures);
            send(ex, 409, err);
            return;
        }

        // 转发外部桩
        Binding.Route route = binding.route(actionId);
        if (route == null) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("status", "rejected");
            err.put("code", "binding_missing");
            err.put("detail", "动作未配置外部绑定");
            send(ex, 501, err);
            return;
        }
        String extResp = binding.forward(route, projectId, v.accepted);

        // 消费卡片（幂等）
        if (cardId != null) {
            cards.consume(UUID.randomUUID().toString().replace("-", ""), cardId, p.userId, actionId,
                    projectId, "card_consumed", "pass", Collections.emptyMap());
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("status", "ok");
        resp.put("actionId", actionId);
        resp.put("result", parseJsonQuiet(extResp));
        send(ex, 200, resp);
    }

    private void cancelCard(HttpExchange ex, JsonNode req, String actionId) throws IOException {
        String tokenJti = principalToken(req);
        String operatorId = principalId(req);
        IdentityResolver.Principal p = identity.resolve(tokenJti, operatorId);
        String cardId = txt(req, "cardId");
        if (cardId == null) {
            send(ex, 400, ApiException.queryInvalid("缺少 cardId").payload());
            return;
        }
        Map<String, Object> info = cards.cardInfo(cardId);
        if (info == null || !p.userId.equals(info.get("actor"))) {
            send(ex, 403, ApiException.noPermission("仅卡片归属人可撤销").payload());
            return;
        }
        boolean ok = cards.consume(UUID.randomUUID().toString().replace("-", ""), cardId,
                p.userId, actionId, info.get("projectId") == null ? null : String.valueOf(info.get("projectId")),
                "card_cancelled", "pass", Collections.emptyMap());
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("status", ok ? "ok" : "idempotent_conflict");
        resp.put("cardId", cardId);
        send(ex, ok ? 200 : 409, resp);
    }

    private void issueAuthCode(HttpExchange ex, JsonNode req) throws IOException {
        String tokenJti = principalToken(req);
        String operatorId = principalId(req);
        IdentityResolver.Principal p = identity.resolve(tokenJti, operatorId);
        if (!"role-B".equals(p.role)) {
            send(ex, 403, ApiException.noPermission("仅 role-B 可签发授权码").payload());
            return;
        }
        String code = "AC" + UUID.randomUUID().toString().replace("-", "").substring(0, 24).toUpperCase();
        authCodes.add(code);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("status", "ok");
        resp.put("authCode", code);
        resp.put("issuer", p.userId);
        send(ex, 200, resp);
    }

    private Map<String, Object> queryLog(String cardId) {
        // 从 t_action_log 读事件（简化：通过 CardStore 暴露的最小查询）
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("cardId", cardId);
        m.put("state", cards.cardState(cardId));
        return m;
    }

    private static String txt(JsonNode n, String k) {
        if (n == null || !n.has(k) || n.get(k).isNull()) return null;
        return n.get(k).asText();
    }

    /** 身份令牌：优先取嵌套 operator.tokenJti（设计口径 {operator:{id,tokenJti}}），回退顶层。 */
    private static String principalToken(JsonNode req) {
        JsonNode op = req.get("operator");
        if (op != null && op.isObject() && op.hasNonNull("tokenJti")) return op.get("tokenJti").asText();
        return txt(req, "tokenJti");
    }

    private static String principalId(JsonNode req) {
        JsonNode op = req.get("operator");
        if (op != null && op.isObject() && op.hasNonNull("id")) return op.get("id").asText();
        return txt(req, "operatorId");
    }

    private static String queryParam(HttpExchange ex, String k) {
        String q = ex.getRequestURI().getQuery();
        if (q == null) return null;
        for (String pair : q.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2 && k.equals(kv[0])) return java.net.URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
        }
        return null;
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static Object parseJsonQuiet(String s) {
        if (s == null || s.isEmpty()) return Collections.emptyMap();
        try { return new ObjectMapper().readValue(s, Object.class); }
        catch (Exception e) { return s; }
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
