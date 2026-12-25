package org.onto.action;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.onto.common.ApiException;
import org.onto.common.IdentityResolver;
import org.onto.common.TraceContext;
import org.onto.common.JsonEnvelope;
import org.onto.common.SparqlHttpClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * onto_actions 全部端点（原型 graphdb/t3/api.py 等价移植）。
 * POST /onto/actions/{id}          首发：判权 → 校参 →（缺则出卡 / 需确认出卡）→ 前置 → 转发
 * POST /onto/actions/{id}/card     回填：校验卡 → 合并 → 重跑校参与前置 → 转发
 * POST /onto/actions/{id}/card/cancel  取消：仅卡片归属人可撤，写 card_cancelled
 * POST /onto/actions/authcodes             A-03 duty：仅 role-B 签发一次性授权码
 * GET  /onto/actions               能力目录（13 动作；字段规格来自本体）
 * GET  /onto/cards?operator=&state= 卡片列表
 * GET  /onto/cards/{cardId}        单卡视图
 * GET  /health, GET /log/{cardId}            观测
 * 判据每请求实时从本体加载（Spec.load），加载失败 fail-closed 503。
 */
class ActionHandler implements HttpHandler {
    private static final int MAX_BODY = 262144;
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern RE_CANCEL = Pattern.compile("^/onto/actions/(A-\\d\\d)/card/cancel$");
    private static final Pattern RE_CARD = Pattern.compile("^/onto/actions/(A-\\d\\d)/card$");
    private static final Pattern RE_ACTION = Pattern.compile("^/onto/actions/(A-\\d\\d)$");
    private static final Pattern RE_CARD_VIEW = Pattern.compile("^/onto/cards/([A-Za-z0-9]+)$");
    private static final Pattern RE_LOG = Pattern.compile("^/log/([A-Za-z0-9]+)$");
    private static final List<String> STATES = List.of("open", "consumed", "cancelled", "expired", "all");

    private final SparqlHttpClient def;
    private final SparqlHttpClient vkg;
    private final IdentityResolver identity;
    private final CardStore cards;
    private final Binding binding;
    private final ObjectMapper M = new ObjectMapper();

    ActionHandler(SparqlHttpClient def, SparqlHttpClient vkg, IdentityResolver identity,
                  CardStore cards, Binding binding) {
        this.def = def;
        this.vkg = vkg;
        this.identity = identity;
        this.cards = cards;
        this.binding = binding;
    }

    /** 判据加载失败（fail-closed → 503 dependency_unavailable）。 */
    private static class SpecUnavailable extends RuntimeException {
        SpecUnavailable(String msg) {
            super(msg);
        }
    }

    private Spec loadSpec() {
        try {
            return Spec.load(def, vkg);
        } catch (Exception e) {
            throw new SpecUnavailable(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /** 主体解析结果（身份失败时 err 非空）。 */
    private static class Principal {
        String actor, role;
        ApiException err;
    }

    private Principal principal(JsonNode operator) {
        Principal p = new Principal();
        String tokenJti = null, opId = null;
        if (operator != null && operator.isObject()) {
            if (operator.hasNonNull("tokenJti")) tokenJti = operator.get("tokenJti").asText();
            if (operator.hasNonNull("id")) opId = operator.get("id").asText();
        }
        p.actor = opId == null || opId.isEmpty() ? "anonymous" : opId;
        try {
            IdentityResolver.Principal rp = identity.resolve(tokenJti, opId);
            p.actor = rp.userId;
            p.role = rp.role;
        } catch (ApiException e) {
            p.err = e;
        }
        return p;
    }

    /** 身份失败时的留痕：依赖库同时不可用时不得覆盖原始 401/503 错误信封。 */
    private void logQuiet(TraceContext ctx, String trace, String cardId, String actor, String actionId, String project,
                          String event, String outcome, Map<String, Object> payload) {
        try {
            cards.log(ctx, trace, cardId, actor, actionId, project, event, outcome, payload);
        } catch (RuntimeException ignored) {
            // fail-closed：返回身份解析的原始错误码（401/503）
        }
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod();
            if ("GET".equalsIgnoreCase(method)) {
                handleGet(ex);
            } else if ("POST".equalsIgnoreCase(method)) {
                handlePost(ex);
            } else {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("status", "rejected");
                m.put("code", "method_not_allowed");
                send(ex, 405, m);
            }
        } finally {
            ex.close();
        }
    }

    // ================================================================ GET

    private void handleGet(HttpExchange ex) {
        try {
            Spec spec = loadSpec();
            routeGet(ex, spec);
        } catch (SpecUnavailable e) {
            sendUnchecked(ex, 503, specUnavailable(e.getMessage()));
        } catch (ApiException e) {
            sendUnchecked(ex, e.httpStatus(), e.payload());
        } catch (Exception e) {
            sendUnchecked(ex, 500, internalError(e));
        }
    }

    private void routeGet(HttpExchange ex, Spec spec) throws IOException {
        String path = ex.getRequestURI().getPath();
        Map<String, String> qs = parseQuery(ex.getRequestURI().getRawQuery());
        TraceContext ctx = null;
        try {
            ctx = TraceContext.from(ex.getRequestHeaders());
        } catch (ApiException ignored) {
            // /health 豁免三要素；其余 GET 端点在下方强制校验
        }

        if (path.equals("/health")) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.put("actions", spec.actionIds().size());
            m.put("logRows", cards.countLogRows());
            m.put("openCards", ctx == null ? 0 : cards.listCards(ctx, null, "open", 100, spec).size());
            m.put("base", binding.base());
            send(ex, 200, m);
            return;
        }
        if (ctx == null) {
            throw ApiException.queryInvalid("缺少宿主三要素（userId / sessionId / traceId）");
        }
        if (path.equals("/onto/actions")) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("actions", spec.catalog());
            send(ex, 200, m);
            return;
        }
        if (path.equals("/onto/cards")) {
            String operator = qs.get("operator");
            String state = qs.containsKey("state") ? qs.get("state") : "open";
            int limit = 20;
            if (qs.containsKey("limit")) {
                try {
                    limit = Math.min(100, Math.max(1, Integer.parseInt(qs.get("limit"))));
                } catch (Exception e) {
                    limit = 20;
                }
            }
            if (!STATES.contains(state)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("status", "rejected");
                m.put("code", "bad_state");
                m.put("allowed", STATES);
                send(ex, 400, m);
                return;
            }
            String actor = operator == null || operator.isEmpty() ? null : operator;
            List<Map<String, Object>> list = cards.listCards(ctx, actor, state, limit, spec);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("count", list.size());
            m.put("state", state);
            m.put("cards", list);
            send(ex, 200, m);
            return;
        }
        Matcher cm = RE_CARD_VIEW.matcher(path);
        if (cm.matches()) {
            Map<String, Object> v = cards.cardView(ctx, cm.group(1), spec);
            if (v == null) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("status", "rejected");
                m.put("code", "card_not_found");
                send(ex, 404, m);
            } else {
                send(ex, 200, v);
            }
            return;
        }
        Matcher lm = RE_LOG.matcher(path);
        if (lm.matches()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("cardId", lm.group(1));
            m.put("events", cards.logEvents(ctx, lm.group(1)));
            send(ex, 200, m);
            return;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "rejected");
        m.put("code", "not_found");
        send(ex, 404, m);
    }

    // ================================================================ POST

    private void handlePost(HttpExchange ex) {
        try {
            byte[] raw = readBody(ex);
            if (raw.length > MAX_BODY) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("status", "rejected");
                m.put("code", "too_large");
                send(ex, 413, m);
                return;
            }
            String text = new String(raw, StandardCharsets.UTF_8);
            JsonNode body;
            try {
                body = text.isEmpty() ? M.createObjectNode() : M.readTree(text);
            } catch (Exception e) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("status", "rejected");
                m.put("code", "bad_json");
                send(ex, 400, m);
                return;
            }
            if (body == null || !body.isObject()) body = M.createObjectNode();
            String path = ex.getRequestURI().getPath();

            if (path.equals("/onto/actions/authcodes")) {
                handleAuthCodes(ex, body);
                return;
            }
            try {
                Spec spec = loadSpec();
                routePost(ex, path, body, spec);
            } catch (SpecUnavailable e) {
                send(ex, 503, specUnavailable(e.getMessage()));
            } catch (ApiException e) {
                send(ex, e.httpStatus(), e.payload());
            } catch (Exception e) {
                send(ex, 500, internalError(e));
            }
        } catch (IOException e) {
            // 连接异常：尽力回 500，不能再抛
            sendUnchecked(ex, 500, internalError(e));
        }
    }

    private void routePost(HttpExchange ex, String path, JsonNode body, Spec spec) throws IOException {
        TraceContext ctx = TraceContext.from(ex.getRequestHeaders(), body);
        Matcher m = RE_CANCEL.matcher(path);
        if (m.matches()) {
            Resp out = handleCardCancel(ctx, m.group(1), body, spec);
            send(ex, out.status, out.body);
            return;
        }
        m = RE_CARD.matcher(path);
        if (m.matches()) {
            Resp out = handleCard(ctx, m.group(1), body, spec, authCode(body));
            send(ex, out.status, out.body);
            return;
        }
        m = RE_ACTION.matcher(path);
        if (m.matches()) {
            Resp out = handleCall(ctx, m.group(1), body, spec, authCode(body));
            send(ex, out.status, out.body);
            return;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "rejected");
        out.put("code", "unknown_route");
        send(ex, 404, out);
    }

    private void handleAuthCodes(HttpExchange ex, JsonNode body) throws IOException {
        Principal p = principal(body.get("operator"));
        if (p.err != null) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("code", p.err.error().code());
            out.put("detail", p.err.detail());
            out.put("stage", "identity");
            send(ex, p.err.httpStatus(), out);
            return;
        }
        TraceContext ctx = TraceContext.from(ex.getRequestHeaders(), body);
        String trace = ctx.traceId;
        String project = text(body, "projectCode");
        String code = text(body, "code");
        CardStore.AuthIssue r = cards.issueAuthCode(ctx, trace, List.of(p.role), project, code, p.actor);
        Map<String, Object> out = new LinkedHashMap<>();
        if (!r.ok) {
            out.put("status", "rejected");
            out.put("code", r.errCode);
            out.put("reason", r.reason);
            send(ex, r.status, out);
            return;
        }
        out.put("status", "issued");
        out.put("code", r.code);
        send(ex, 200, out);
    }

    // ---------------- 首发 ----------------

    private Resp handleCall(TraceContext ctx, String actionId, JsonNode body, Spec spec, String authCode) {
        String trace = ctx.traceId;
        JsonNode operator = body.get("operator");
        Principal p = principal(operator);
        Map<String, Object> params = objectMap(body.get("params"));
        String project = projectOf(params);

        if (p.err != null) {
            Map<String, Object> pl = new LinkedHashMap<>();
            pl.put("stage", "identity");
            pl.put("code", p.err.error().code());
            pl.put("detail", clip(p.err.detail(), 160));
            logQuiet(ctx, trace, null, p.actor, actionId, project, "gate_reject", "reject", pl);
            Map<String, Object> out = new LinkedHashMap<>(p.err.payload());
            out.put("stage", "identity");
            out.put("traceId", trace);
            return res(p.err.httpStatus(), out);
        }

        if (!project.isEmpty() && !project.chars().allMatch(c -> c >= '0' && c <= '9')) {
            List<Map<String, Object>> inv = new ArrayList<>();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("field", "projectId");
            item.put("value", project);
            item.put("why", "须为内部序号（数字）或实例 IRI");
            inv.add(item);
            Map<String, Object> pl = new LinkedHashMap<>();
            pl.put("stage", "param");
            pl.put("code", "param_invalid");
            pl.put("invalid", inv);
            cards.log(ctx, trace, null, p.actor, actionId, "", "gate_reject", "reject", pl);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("stage", "param");
            out.put("traceId", trace);
            out.put("code", "param_invalid");
            out.put("invalid", inv);
            return res(400, out);
        }

        Boolean dutyOk = true;
        if ("A-03".equals(actionId)) dutyOk = cards.authCodeValid(ctx, authCode, project);
        Gate.Result r = Gate.authorize(spec, actionId, List.of(p.role), dutyOk);
        if (!r.ok) {
            Map<String, Object> pl = new LinkedHashMap<>();
            pl.put("stage", "auth");
            pl.put("code", r.code);
            pl.put("reason", r.reason);
            cards.log(ctx, trace, null, p.actor, actionId, project, "gate_reject", "reject", pl);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("stage", "auth");
            out.put("traceId", trace);
            out.put("code", r.code);
            out.put("reason", r.reason);
            out.put("detail", r.detail);
            return res(r.http, out);
        }

        Gate.Result v = Gate.validate(spec, actionId, params, binding.requiredExtra());
        if ("param_invalid".equals(v.code)) {
            Map<String, Object> pl = new LinkedHashMap<>();
            pl.put("stage", "param");
            pl.put("code", v.code);
            pl.put("invalid", v.invalid);
            cards.log(ctx, trace, null, p.actor, actionId, project, "gate_reject", "reject", pl);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("stage", "param");
            out.put("traceId", trace);
            out.put("code", "param_invalid");
            out.put("invalid", v.invalid);
            return res(400, out);
        }
        if (!v.ok && !"param_missing".equals(v.code)) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("stage", "param");
            out.put("traceId", trace);
            out.put("code", v.code);
            out.put("reason", v.reason);
            return res(v.http, out);
        }

        // A-01 签约登记：受理即建档并分配内部序号（projectName 已给出时；未给出则先出卡补录）
        if ("A-01".equals(actionId) && project.isEmpty()) {
            Object pn = v.params.get("projectName");
            if (pn != null && !String.valueOf(pn).isEmpty()) {
                Object pc = v.params.get("projectCode");
                CardStore.ProjCreate cr = cards.createProject(String.valueOf(pn),
                        pc == null ? null : String.valueOf(pc));
                if (!cr.ok) {
                    Map<String, Object> pl = new LinkedHashMap<>();
                    pl.put("stage", "project_create");
                    pl.put("code", cr.code);
                    pl.put("detail", cr.why);
                    cards.log(ctx, trace, null, p.actor, actionId, "", "gate_reject", "reject", pl);
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("status", "rejected");
                    out.put("stage", "project");
                    out.put("traceId", trace);
                    out.put("code", cr.code);
                    out.put("why", cr.why);
                    int st = ("param_invalid".equals(cr.code) || "project_code_duplicate".equals(cr.code))
                            ? 400 : 500;
                    return res(st, out);
                }
                project = cr.pid;
                params.put("projectId", project);
                v.params.put("projectId", project);
            }
        }

        if ("param_missing".equals(v.code)) {
            CardStore.OpenCard oc = cards.cardOpen(ctx, trace, p.actor, actionId, project, "fill",
                    v.missing, v.params);
            Map<String, Object> view = cards.cardView(ctx, oc.cardId, spec);
            if (view == null) view = new LinkedHashMap<>();
            view.put("traceId", trace);
            return res(200, view);
        }

        Spec.Action a = spec.actions.get(actionId);
        String req = a == null ? "false" : a.hitlRequired;
        if ("true".equals(req) || "conditional".equals(req)) {
            CardStore.OpenCard oc = cards.cardOpen(ctx, trace, p.actor, actionId, project, "confirm",
                    new ArrayList<>(), v.params);
            Map<String, Object> view = cards.cardView(ctx, oc.cardId, spec);
            if (view == null) view = new LinkedHashMap<>();
            view.put("traceId", trace);
            return res(200, view);
        }
        return judgeAndForward(spec, ctx, trace, p.actor, actionId, project, v.params);
    }

    // ---------------- 回填 ----------------

    private Resp handleCard(TraceContext ctx, String actionId, JsonNode body, Spec spec, String authCode) {
        String trace = ctx.traceId;
        JsonNode operator = body.get("operator");
        Principal p = principal(operator);
        String cardId = text(body, "cardId");
        Map<String, Object> fields = objectMap(body.get("fields"));

        if (p.err != null) {
            String actor = p.actor;
            Map<String, Object> pl = new LinkedHashMap<>();
            pl.put("stage", "identity");
            pl.put("code", p.err.error().code());
            pl.put("detail", clip(p.err.detail(), 160));
            logQuiet(ctx, trace, cardId, actor, actionId, null, "gate_reject", "reject", pl);
            Map<String, Object> out = new LinkedHashMap<>(p.err.payload());
            out.put("stage", "identity");
            out.put("traceId", trace);
            return res(p.err.httpStatus(), out);
        }

        CardStore.CardInfo info = cards.cardInfo(ctx, cardId);
        if (info == null) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("code", "card_not_found");
            out.put("traceId", trace);
            return res(404, out);
        }
        String project = info.project;
        if (!info.actionId.equals(actionId)) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("code", "card_mismatch");
            out.put("traceId", trace);
            out.put("why", "卡片属于 " + info.actionId);
            return res(409, out);
        }
        if (!info.actor.equals(p.actor)) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("code", "card_mismatch");
            out.put("traceId", trace);
            out.put("why", "卡片属于他人");
            return res(409, out);
        }
        String st = cards.cardEventState(ctx, cardId);
        if ("consumed".equals(st)) return cardErr(409, "card_consumed", trace);
        if ("cancelled".equals(st)) return cardErr(409, "card_cancelled", trace);
        if (!"open".equals(st)) return cardErr(404, "card_not_found", trace);

        String exp = info.payload.get("expires_at") == null ? null : String.valueOf(info.payload.get("expires_at"));
        if (exp != null && !exp.isEmpty()) {
            try {
                LocalDateTime expDt = LocalDateTime.parse(exp, FMT);
                if (expDt.isBefore(LocalDateTime.now())) {
                    Map<String, Object> pl = new LinkedHashMap<>();
                    pl.put("stage", "card");
                    pl.put("code", "card_expired");
                    pl.put("cardId", cardId);
                    cards.log(ctx, trace, null, p.actor, actionId, project, "gate_reject", "reject", pl);
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("status", "rejected");
                    out.put("code", "card_expired");
                    out.put("traceId", trace);
                    out.put("expiresAt", exp);
                    return res(409, out);
                }
            } catch (Exception ignored) {
            }
        }

        Boolean dutyOk = true;
        if ("A-03".equals(actionId)) dutyOk = cards.authCodeValid(ctx, authCode, project);
        Gate.Result r = Gate.authorize(spec, actionId, List.of(p.role), dutyOk);
        if (!r.ok) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("stage", "auth");
            out.put("code", r.code);
            out.put("traceId", trace);
            out.put("reason", r.reason);
            return res(r.http, out);
        }

        Map<String, Object> params = new LinkedHashMap<>();
        Object pm = info.payload.get("present_map");
        if (pm instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) pm).entrySet()) {
                params.put(String.valueOf(e.getKey()), e.getValue());
            }
        }
        for (Map.Entry<String, Object> e : fields.entrySet()) {
            if ("_confirm".equals(e.getKey())) continue;
            params.put(e.getKey(), e.getValue());
        }
        params.put("projectId", project);

        String mode = info.payload.get("mode") == null ? "fill" : String.valueOf(info.payload.get("mode"));
        if ("confirm".equals(mode) && !Boolean.TRUE.equals(fields.get("_confirm"))) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("code", "confirm_required");
            out.put("traceId", trace);
            out.put("why", "确认卡须提交 _confirm=true");
            return res(400, out);
        }

        Gate.Result v = Gate.validate(spec, actionId, params, binding.requiredExtra());
        if ("param_missing".equals(v.code)) {
            List<Object> missNames = new ArrayList<>();
            for (Map<String, Object> mm : v.missing) missNames.add(mm.get("field"));
            Map<String, Object> pl = new LinkedHashMap<>();
            pl.put("stage", "param");
            pl.put("code", "card_incomplete");
            pl.put("missing", missNames);
            cards.log(ctx, trace, null, p.actor, actionId, project, "gate_reject", "reject", pl);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("code", "card_incomplete");
            out.put("traceId", trace);
            out.put("missing", missNames);
            out.put("why", "补齐后请重开卡片");
            return res(400, out);
        }
        if ("param_invalid".equals(v.code)) {
            Map<String, Object> pl = new LinkedHashMap<>();
            pl.put("stage", "param");
            pl.put("code", "param_invalid");
            pl.put("invalid", v.invalid);
            cards.log(ctx, trace, null, p.actor, actionId, project, "gate_reject", "reject", pl);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("code", "param_invalid");
            out.put("traceId", trace);
            out.put("invalid", v.invalid);
            return res(400, out);
        }
        if (!v.ok) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("stage", "param");
            out.put("code", v.code);
            out.put("traceId", trace);
            out.put("reason", v.reason);
            return res(v.http, out);
        }

        // A-01 签约登记：出卡时尚未建档（卡上无序号）→ 此时字段齐全，建档并分配内部序号
        if ("A-01".equals(actionId) && project.isEmpty()) {
            Object pn = v.params.get("projectName");
            Object pc = v.params.get("projectCode");
            CardStore.ProjCreate cr = cards.createProject(pn == null ? null : String.valueOf(pn),
                    pc == null ? null : String.valueOf(pc));
            if (!cr.ok) {
                Map<String, Object> pl = new LinkedHashMap<>();
                pl.put("stage", "project_create");
                pl.put("code", cr.code);
                pl.put("detail", cr.why);
                cards.log(ctx, trace, cardId, p.actor, actionId, "", "gate_reject", "reject", pl);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("status", "rejected");
                out.put("stage", "project");
                out.put("code", cr.code);
                out.put("traceId", trace);
                out.put("why", cr.why);
                int stc = ("param_invalid".equals(cr.code) || "project_code_duplicate".equals(cr.code))
                        ? 400 : 500;
                return res(stc, out);
            }
            project = cr.pid;
            v.params.put("projectId", project);
        }

        // 抢占：插入 card_consumed，唯一约束挡住并发第二次
        Map<String, Object> claim = new LinkedHashMap<>();
        claim.put("fields", fields);
        claim.put("mode", mode);
        boolean won = cards.logTry(ctx, trace, cardId, p.actor, actionId, project, "card_consumed", "pass", claim);
        if (!won) return cardErr(409, "card_consumed", trace);

        return judgeAndForward(spec, ctx, trace, p.actor, actionId, project, v.params);
    }

    private Resp judgeAndForward(Spec spec, TraceContext ctx, String trace, String actor, String actionId,
                                       String project, Map<String, Object> params) {
        Gate.Result g = Gate.precondition(spec, actionId, project, Gate.askOf(vkg), false);
        if (!g.ok) {
            Map<String, Object> pl = new LinkedHashMap<>();
            pl.put("stage", "precond");
            pl.put("code", g.code);
            pl.put("failures", g.failures);
            cards.log(ctx, trace, null, actor, actionId, project, "gate_reject", "reject", pl);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("stage", "precond");
            out.put("traceId", trace);
            out.put("code", g.code);
            out.put("failures", g.failures);
            out.put("skipped", g.skipped);
            return res(g.http, out);
        }

        Binding.Forward fw = binding.forward(spec, actionId, project, params, ctx, trace, actor);
        if (fw == null) {
            fw = new Binding.Forward(null, M.createObjectNode().put("code", "binding_missing").put("detail", actionId));
        }
        JsonNode receipt = fw.body == null ? M.createObjectNode() : fw.body;
        Binding.ReceiptCheck check = binding.checkReceipt(actionId, fw);
        if (!check.good) {
            Map<String, Object> pl = new LinkedHashMap<>();
            pl.put("code", receipt.path("code").isMissingNode() ? null : receipt.path("code").asText(null));
            pl.put("why", check.why);
            pl.put("upstream", fw.http);
            pl.put("receipt", receipt);
            cards.log(ctx, trace, null, actor, actionId, project, "forward_fail", "error", pl);
            boolean is4xx = fw.http != null && fw.http >= 400 && fw.http < 500;
            int status = (check.outCode == 409 || is4xx) ? 409 : 502;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("stage", "forward");
            out.put("traceId", trace);
            out.put("code", (check.outCode >= 400 && check.outCode < 500) ? "forward_rejected" : "forward_failed");
            out.put("why", check.why);
            out.put("upstream", receipt);
            return res(status, out);
        }

        Map<String, Object> okPayload = new LinkedHashMap<>();
        okPayload.put("receipt", receipt);
        cards.log(ctx, trace, null, actor, actionId, project, "forward_ok", "pass", okPayload);
        if ("A-03".equals(actionId)) {
            Map<String, Object> used = new LinkedHashMap<>();
            used.put("code", params.get("authCode"));
            cards.log(ctx, trace, null, actor, actionId, project, "auth_code_used", "pass", used);
        }
        List<String> skipped = new ArrayList<>();
        for (Map<String, Object> s : g.skipped) skipped.add(String.valueOf(s.get("shape")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "applied");
        out.put("traceId", trace);
        out.put("actionId", actionId);
        out.put("project", project);
        out.put("receipt", receipt);
        out.put("skipped", skipped);
        return res(200, out);
    }

    // ---------------- 取消（卡片归属人撤卡，不产生业务后果） ----------------

    private Resp handleCardCancel(TraceContext ctx, String actionId, JsonNode body, Spec spec) {
        String trace = ctx.traceId;
        JsonNode operator = body.get("operator");
        Principal p = principal(operator);
        String cardId = text(body, "cardId");

        if (p.err != null) {
            Map<String, Object> out = new LinkedHashMap<>(p.err.payload());
            out.put("stage", "identity");
            out.put("traceId", trace);
            return res(p.err.httpStatus(), out);
        }
        CardStore.CardInfo info = cards.cardInfo(ctx, cardId);
        if (info == null) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("code", "card_not_found");
            out.put("traceId", trace);
            return res(404, out);
        }
        if (!info.actionId.equals(actionId)) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("code", "card_mismatch");
            out.put("traceId", trace);
            out.put("why", "卡片属于 " + info.actionId);
            return res(409, out);
        }
        if (!info.actor.equals(p.actor)) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "rejected");
            out.put("code", "card_mismatch");
            out.put("traceId", trace);
            out.put("why", "卡片属于他人");
            return res(409, out);
        }
        String st = cards.cardEventState(ctx, cardId);
        if ("consumed".equals(st)) return cardErr(409, "card_consumed", trace);
        if ("cancelled".equals(st)) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "cancelled");
            out.put("cardId", cardId);
            out.put("state", "cancelled");
            out.put("actionId", actionId);
            out.put("traceId", trace);
            out.put("replayed", true);
            return res(200, out);
        }
        String exp = info.payload.get("expires_at") == null ? null : String.valueOf(info.payload.get("expires_at"));
        if (exp != null && !exp.isEmpty()) {
            try {
                if (LocalDateTime.parse(exp, FMT).isBefore(LocalDateTime.now())) {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("status", "rejected");
                    out.put("code", "card_expired");
                    out.put("traceId", trace);
                    out.put("expiresAt", exp);
                    return res(409, out);
                }
            } catch (Exception ignored) {
            }
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reason", text(body, "reason"));
        boolean ok = cards.logTry(ctx, trace, cardId, p.actor, actionId, info.project,
                "card_cancelled", "pass", payload);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "cancelled");
        out.put("cardId", cardId);
        out.put("state", "cancelled");
        out.put("actionId", actionId);
        out.put("traceId", trace);
        out.put("replayed", !ok);
        return res(200, out);
    }

    // ================================================================ 工具

    private static class Resp {
        final int status;
        final Object body;

        Resp(int status, Object body) {
            this.status = status;
            this.body = body;
        }
    }

    private static Resp res(int status, Object body) {
        return new Resp(status, body);
    }

    private static Resp cardErr(int status, String code, String trace) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "rejected");
        out.put("code", code);
        out.put("traceId", trace);
        return res(status, out);
    }

    private Map<String, Object> specUnavailable(String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "rejected");
        m.put("code", "dependency_unavailable");
        m.put("reason", "本体判据加载失败");
        m.put("detail", detail == null ? "" : clip(detail, 200));
        return m;
    }

    private Map<String, Object> internalError(Exception e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "error");
        m.put("code", "internal_error");
        String d = e.getMessage() == null ? e.toString() : e.getMessage();
        m.put("detail", clip(d, 200));
        return m;
    }

    private static String clip(String s, int n) {
        if (s == null) return null;
        return s.length() > n ? s.substring(0, n) : s;
    }

    /** authCode 优先从 params 取（params-void 的声明参数），顶层保留兼容。 */
    private static String authCode(JsonNode body) {
        JsonNode params = body.get("params");
        if (params != null && params.isObject()) {
            String v = text(params, "authCode");
            if (v != null && !v.isEmpty()) return v;
        }
        return text(body, "authCode");
    }

    private static String text(JsonNode n, String k) {
        if (n == null || !n.has(k) || n.get(k).isNull()) return null;
        JsonNode v = n.get(k);
        return v.isValueNode() ? v.asText() : v.toString();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> objectMap(JsonNode n) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (n == null || !n.isObject()) return out;
        try {
            Map<String, Object> m = M.convertValue(n, new TypeReference<LinkedHashMap<String, Object>>() {});
            if (m != null) out.putAll(m);
        } catch (Exception ignored) {
        }
        return out;
    }

    private static String projectOf(Map<String, Object> params) {
        if (params == null) return "";
        Object p = params.get("projectId");
        if (p == null) return "";
        String s = String.valueOf(p);
        if (s.isEmpty()) return "";
        int i = Math.max(s.lastIndexOf('#'), s.lastIndexOf('/'));
        return i >= 0 ? s.substring(i + 1) : s;
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String pair : raw.split("&")) {
            int i = pair.indexOf('=');
            String k = i >= 0 ? pair.substring(0, i) : pair;
            String v = i >= 0 ? pair.substring(i + 1) : "";
            out.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return out;
    }

    private static byte[] readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_BODY) return new byte[MAX_BODY + 1];
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    private static void send(HttpExchange ex, int status, Object body) throws IOException {
        byte[] data = JsonEnvelope.toJson(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    private static void sendUnchecked(HttpExchange ex, int status, Object body) {
        try {
            send(ex, status, body);
        } catch (IOException ignored) {
        }
    }

    /** 供测试判断过期时间格式。 */
    static LocalDateTime parseExpires(String s) {
        return LocalDateTime.parse(s, FMT);
    }
}
