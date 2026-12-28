package org.onto.action;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.alibaba.druid.pool.DruidDataSource;
import org.onto.common.DbConfig;
import org.onto.common.EventLogWriter;
import org.onto.common.TraceContext;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 卡片与动作事件（统一留痕 t_audit_log，经 sp_event_append 追加）。
 * 卡片状态由事件推导：action.card_issue → open；action.card_consumed → consumed；
 * action.card_cancelled → cancelled；expires_at 过期 → expired（惰性判定）。
 * 业务幂等由 payload._idem 在过程内按三元组+事件类型去重（同卡同类事件仅一次）。
 * 另承载 A-01 建档（t_project 自增序号）与 A-03 一次性授权码的日志查询。
 */
public class CardStore {
    public static final int TTL_SEC = 15 * 60;
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final EventLogWriter log;
    private final DruidDataSource bizDs;    // 业务库 pmg（pmg_app）：t_project（A-01 建档）
    private final ObjectMapper M = new ObjectMapper();

    public CardStore(DbConfig cfg) {
        this.log = new EventLogWriter(cfg);
        this.bizDs = cfg.bizDataSource("pmg_app", "PMG_APP_PASSWORD", 2);
    }

    /** 携带 SQL errno 的异常（1062 幂等冲突等）。 */
    public static class SqlErr extends RuntimeException {
        public final int errno;

        public SqlErr(int errno, String msg) {
            super(msg);
            this.errno = errno;
        }
    }

    private static String lit(String v) {
        if (v == null) return "NULL";
        String s = v.replace("\\", "\\\\").replace("'", "''");
        return "'" + s + "'";
    }

    /** 追加一条动作事件；返回 biz_seq_（0 表示 _idem 幂等命中，未落库）。 */
    public long log(TraceContext ctx, String trace, String cardId, String actor, String actionId, String project,
                    String event, String outcome, Map<String, Object> payload) {
        Map<String, Object> p = new LinkedHashMap<>();
        if (payload != null) p.putAll(payload);
        p.put("traceId", trace);
        p.put("cardId", cardId);
        p.put("actor", actor);
        p.put("actionId", actionId);
        p.put("project", project == null ? "" : project);
        p.put("outcome", outcome);
        p.put("ts", LocalDateTime.now().format(FMT));
        return log.append(ctx, "action." + event, p).bizSeq();
    }

    /** 追加成功返回 true；_idem 幂等命中（bizSeq=0）返回 false。 */
    public boolean logTry(TraceContext ctx, String trace, String cardId, String actor, String actionId, String project,
                          String event, String outcome, Map<String, Object> payload) {
        Map<String, Object> p = new LinkedHashMap<>();
        if (payload != null) p.putAll(payload);
        if (cardId != null && !cardId.isEmpty()) p.put("_idem", cardId);
        return log(ctx, trace, cardId, actor, actionId, project, event, outcome, p) > 0;
    }

    // ---------------- 卡片（状态由事件推导） ----------------

    public static class OpenCard {
        public String cardId, expiresAt;
    }

    public OpenCard cardOpen(TraceContext ctx, String trace, String actor, String actionId, String project, String mode,
                             List<Map<String, Object>> missing, Map<String, Object> presentMap) {
        OpenCard oc = new OpenCard();
        oc.cardId = "C" + UUID.randomUUID().toString().replace("-", "").substring(0, 25);
        oc.expiresAt = LocalDateTime.now().plusSeconds(TTL_SEC).format(FMT);
        Map<String, Object> pm = presentMap == null ? new LinkedHashMap<>() : presentMap;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("mode", mode);
        payload.put("missing", missing == null ? new ArrayList<>() : missing);
        payload.put("present", new ArrayList<>(pm.keySet()));
        payload.put("present_map", pm);
        payload.put("expires_at", oc.expiresAt);
        payload.put("ttl", TTL_SEC);
        log(ctx, trace, oc.cardId, actor, actionId, project, "card_issue", "pending", payload);
        return oc;
    }

    public static class CardInfo {
        public Map<String, Object> payload;
        public String ts, actionId, project, actor;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMap(Object s) {
        if (s == null) return new LinkedHashMap<>();
        if (s instanceof Map) return (Map<String, Object>) s;
        try {
            return M.readValue(String.valueOf(s), new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    public CardInfo cardInfo(TraceContext ctx, String cardId) {
        if (cardId == null) return null;
        String sql = "SELECT payload_json, DATE_FORMAT(occurred_at,'%Y-%m-%d %H:%i:%s') "
                + "FROM t_audit_log WHERE user_id=? AND session_id=? AND trace_id=? "
                + "AND event_type='action.card_issue' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.cardId'))=? "
                + "ORDER BY biz_seq DESC LIMIT 1";
        List<Map<String, Object>> rows = log.query(sql, ctx.userId, ctx.sessionId, ctx.traceId, cardId);
        if (rows.isEmpty()) return null;
        Map<String, Object> r = rows.get(0);
        CardInfo ci = new CardInfo();
        ci.payload = parseMap(r.get("payload_json"));
        ci.ts = String.valueOf(r.get("DATE_FORMAT(occurred_at,'%Y-%m-%d %H:%i:%s')"));
        ci.actionId = str(ci.payload.get("actionId"));
        ci.project = str(ci.payload.get("project"));
        ci.actor = str(ci.payload.get("actor"));
        return ci;
    }

    /** 卡片生命周期状态（事件侧）：consumed / cancelled / open / missing。 */
    public String cardEventState(TraceContext ctx, String cardId) {
        if (cardId == null) return "missing";
        Set<String> types = new HashSet<>();
        String sql = "SELECT event_type FROM t_audit_log WHERE user_id=? AND session_id=? AND trace_id=? "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.cardId'))=? "
                + "AND event_type IN ('action.card_consumed','action.card_cancelled','action.card_issue')";
        for (Map<String, Object> r : log.query(sql, ctx.userId, ctx.sessionId, ctx.traceId, cardId)) {
            types.add(String.valueOf(r.get("event_type")));
        }
        if (types.contains("action.card_consumed")) return "consumed";
        if (types.contains("action.card_cancelled")) return "cancelled";
        if (types.contains("action.card_issue")) return "open";
        return "missing";
    }

    private static Set<String> marks(String raw) {
        Set<String> out = new HashSet<>();
        if (raw == null || raw.isEmpty() || "NULL".equals(raw)) return out;
        for (String x : raw.split(",")) if (!x.isEmpty()) out.add(x);
        return out;
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private LocalDateTime parseExpires(Object exp) {
        if (exp == null) return null;
        try {
            return LocalDateTime.parse(String.valueOf(exp), FMT);
        } catch (Exception e) {
            return null;
        }
    }

    /** 卡片视图：渲染所需的一切（字段规格来自当前本体快照 Spec）。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> buildView(String cardId, String actor, String actionId, String project,
                                          Map<String, Object> payload, Set<String> marks, Spec spec) {
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> pl = payload == null ? new LinkedHashMap<>() : payload;
        Object expObj = pl.get("expires_at");
        String exp = expObj == null ? null : String.valueOf(expObj);
        LocalDateTime expDt = parseExpires(expObj);
        String state;
        if (marks.contains("action.card_consumed")) state = "consumed";
        else if (marks.contains("action.card_cancelled")) state = "cancelled";
        else if (expDt != null && expDt.isBefore(now)) state = "expired";
        else state = "open";
        String mode = pl.get("mode") == null ? "fill" : String.valueOf(pl.get("mode"));
        Map<String, Object> presentMap = pl.get("present_map") instanceof Map
                ? (Map<String, Object>) pl.get("present_map") : new LinkedHashMap<>();
        Spec.Action a = spec == null ? null : spec.actions.get(actionId);
        String title = a != null && a.label != null && !a.label.isEmpty() ? a.label : actionId;

        Map<String, Object> v = new LinkedHashMap<>();
        v.put("status", "open".equals(state) ? "need_input" : "closed");
        v.put("cardId", cardId);
        v.put("state", state);
        v.put("actionId", actionId);
        v.put("title", title);
        v.put("project", project);
        v.put("actor", actor);
        v.put("mode", mode);
        v.put("expiresAt", exp);
        Long ttl = null;
        if (expDt != null) ttl = Math.max(0L, Duration.between(now, expDt).getSeconds());
        v.put("ttlRemaining", ttl);
        v.put("missing", pl.get("missing") instanceof List ? pl.get("missing") : new ArrayList<>());
        v.put("present", pl.get("present") instanceof List ? pl.get("present") : new ArrayList<>());
        v.put("fields", spec == null ? new ArrayList<>() : spec.fieldSpec(actionId, presentMap));
        List<Map<String, Object>> actions = new ArrayList<>();
        Map<String, Object> sub = new LinkedHashMap<>();
        sub.put("id", "submit");
        sub.put("label", "提交");
        actions.add(sub);
        Map<String, Object> can = new LinkedHashMap<>();
        can.put("id", "cancel");
        can.put("label", "取消");
        actions.add(can);
        v.put("actions", actions);
        if ("confirm".equals(mode)) {
            Map<String, Object> cf = new LinkedHashMap<>();
            cf.put("actionId", actionId);
            cf.put("project", project);
            cf.put("params", presentMap);
            v.put("confirm", cf);
        }
        return v;
    }

    /** 单卡视图；卡不存在返回 null。 */
    public Map<String, Object> cardView(TraceContext ctx, String cardId, Spec spec) {
        CardInfo info = cardInfo(ctx, cardId);
        if (info == null) return null;
        String sql = "SELECT GROUP_CONCAT(DISTINCT event_type) FROM t_audit_log "
                + "WHERE user_id=? AND session_id=? AND trace_id=? "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.cardId'))=? "
                + "AND event_type IN ('action.card_consumed','action.card_cancelled')";
        List<Map<String, Object>> rows = log.query(sql, ctx.userId, ctx.sessionId, ctx.traceId, cardId);
        Set<String> marks = rows.isEmpty() ? new HashSet<>()
                : marks(String.valueOf(rows.get(0).get("GROUP_CONCAT(DISTINCT event_type)")));
        return buildView(cardId, info.actor, info.actionId, info.project, info.payload, marks, spec);
    }

    /** 卡片列表：一次查询取全部 issue + 生命周期标记。 */
    public List<Map<String, Object>> listCards(TraceContext ctx, String actor, String state, int limit, Spec spec) {
        String sql = "SELECT JSON_UNQUOTE(JSON_EXTRACT(i.payload_json,'$.cardId')) AS card_id, "
                + "JSON_UNQUOTE(JSON_EXTRACT(i.payload_json,'$.actor')) AS actor, "
                + "JSON_UNQUOTE(JSON_EXTRACT(i.payload_json,'$.actionId')) AS action_id, "
                + "JSON_UNQUOTE(JSON_EXTRACT(i.payload_json,'$.project')) AS project, "
                + "i.payload_json, "
                + "(SELECT GROUP_CONCAT(DISTINCT c.event_type) FROM t_audit_log c "
                + " WHERE c.user_id=i.user_id AND c.session_id=i.session_id AND c.trace_id=i.trace_id "
                + " AND c.event_type IN ('action.card_consumed','action.card_cancelled') "
                + " AND JSON_UNQUOTE(JSON_EXTRACT(c.payload_json,'$.cardId'))="
                + "     JSON_UNQUOTE(JSON_EXTRACT(i.payload_json,'$.cardId'))) AS marks "
                + "FROM t_audit_log i WHERE i.user_id=? AND i.session_id=? AND i.trace_id=? "
                + "AND i.event_type='action.card_issue' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(i.payload_json,'$.cardId')) IS NOT NULL "
                + "ORDER BY i.biz_seq DESC LIMIT 100";
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : log.query(sql, ctx.userId, ctx.sessionId, ctx.traceId)) {
            String cid = str(r.get("card_id"));
            String actorRow = str(r.get("actor"));
            if (actor != null && !actor.isEmpty() && !actor.equals(actorRow)) continue;
            Map<String, Object> v = buildView(cid, actorRow, str(r.get("action_id")), str(r.get("project")),
                    parseMap(r.get("payload_json")), marks(str(r.get("marks"))), spec);
            if (state != null && !state.isEmpty() && !"all".equals(state)
                    && !state.equals(v.get("state"))) continue;
            out.add(v);
            if (out.size() >= limit) break;
        }
        return out;
    }

    /** /log/{cardId}：按 biz_seq 还原事件轨迹。 */
    public List<Map<String, Object>> logEvents(TraceContext ctx, String cardId) {
        String sql = "SELECT DATE_FORMAT(occurred_at,'%Y-%m-%d %H:%i:%s') AS ts, event_type, payload_json "
                + "FROM t_audit_log WHERE user_id=? AND session_id=? AND trace_id=? "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.cardId'))=? ORDER BY biz_seq";
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : log.query(sql, ctx.userId, ctx.sessionId, ctx.traceId, cardId)) {
            Map<String, Object> p = parseMap(r.get("payload_json"));
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("ts", r.get("ts"));
            e.put("event", String.valueOf(r.get("event_type")).replaceFirst("^action\\.", ""));
            e.put("outcome", p.get("outcome"));
            e.put("actor", p.get("actor"));
            e.put("payload", p);
            out.add(e);
        }
        return out;
    }

    public long countLogRows() {
        List<Map<String, Object>> rows = log.query("SELECT COUNT(*) AS n FROM t_audit_log");
        return rows.isEmpty() ? 0L : ((Number) rows.get(0).get("n")).longValue();
    }

    // ---------------- 授权码（A-03 duty） ----------------

    public static class AuthIssue {
        public boolean ok;
        public String code, errCode, reason;
        public int status = 200;
    }

    public AuthIssue issueAuthCode(TraceContext ctx, String trace, List<String> roles, String project, String code, String actor) {
        AuthIssue r = new AuthIssue();
        if (roles == null || !roles.contains("role-B")) {
            r.errCode = "prohibition";
            r.reason = "仅管理者（role-B）可签发授权码";
            r.status = 403;
            return r;
        }
        if (code == null || code.isEmpty()) {
            code = "AC" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("code", code);
        payload.put("issuedBy", "role-B");
        log(ctx, trace, null, actor, "A-03", project, "auth_code_issue", "pass", payload);
        r.ok = true;
        r.code = code;
        return r;
    }

    public boolean authCodeValid(TraceContext ctx, String code, String project) {
        if (code == null || code.isEmpty() || project == null || project.isEmpty()) return false;
        String issueSql = "SELECT payload_json FROM t_audit_log WHERE user_id=? AND session_id=? AND trace_id=? "
                + "AND event_type='action.auth_code_issue' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.project'))=?";
        boolean hit = false;
        for (Map<String, Object> r : log.query(issueSql, ctx.userId, ctx.sessionId, ctx.traceId, project)) {
            Object cobj = parseMap(r.get("payload_json")).get("code");
            if (cobj != null && code.equals(String.valueOf(cobj))) {
                hit = true;
                break;
            }
        }
        if (!hit) return false;
        String usedSql = "SELECT COUNT(*) AS n FROM t_audit_log WHERE user_id=? AND session_id=? AND trace_id=? "
                + "AND event_type='action.auth_code_used' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.project'))=? "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.code'))=?";
        List<Map<String, Object>> rows = log.query(usedSql, ctx.userId, ctx.sessionId, ctx.traceId, project, code);
        return rows.isEmpty() || ((Number) rows.get(0).get("n")).longValue() == 0L;
    }

    // ---------------- A-01 建档 ----------------

    public static class ProjCreate {
        public boolean ok;
        public String pid, code, why;
    }

    private static final java.util.regex.Pattern PROJECT_CODE_RE =
            java.util.regex.Pattern.compile("^[A-Za-z0-9_.\\-]{1,64}$");

    public ProjCreate createProject(String name, String code) {
        ProjCreate r = new ProjCreate();
        String nm = name == null ? "" : name.trim();
        boolean ctrl = nm.chars().anyMatch(ch -> ch < 32);
        if (nm.length() < 1 || nm.length() > 256 || ctrl) {
            r.code = "param_invalid";
            r.why = "projectName 非法（1..256 字，禁控制字符，支持中文）";
            return r;
        }
        String cd = code == null || code.trim().isEmpty() ? null : code.trim();
        if (cd != null && !PROJECT_CODE_RE.matcher(cd).matches()) {
            r.code = "param_invalid";
            r.why = "projectCode 非法（非空时须为 1..64 位字母数字_.-）";
            return r;
        }
        String sql = cd == null
                ? "INSERT INTO t_project (project_name) VALUES (" + lit(nm) + ")"
                : "INSERT INTO t_project (project_name, project_code) VALUES ("
                        + lit(nm) + "," + lit(cd) + ")";
        try (Connection c = bizDs.getConnection()) {
            try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    if (rs.next() && rs.getLong(1) > 0) {
                        r.ok = true;
                        r.pid = String.valueOf(rs.getLong(1));
                        return r;
                    }
                }
            }
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT LAST_INSERT_ID()")) {
                if (rs.next() && rs.getLong(1) > 0) {
                    r.ok = true;
                    r.pid = String.valueOf(rs.getLong(1));
                    return r;
                }
            }
            r.code = "project_create_failed";
            r.why = "未取到内部序号";
            return r;
        } catch (SQLException e) {
            if (e.getErrorCode() == 1062) {
                r.code = "project_code_duplicate";
                r.why = "项目编号已存在，不能重复建档";
            } else {
                r.code = "project_create_failed";
                String m = e.getMessage() == null ? "建档失败" : e.getMessage();
                r.why = m.length() > 120 ? m.substring(0, 120) : m;
            }
            return r;
        }
    }
}
