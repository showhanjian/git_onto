package org.onto.action;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.onto.common.DbConfig;

import java.security.MessageDigest;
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
 * 事件日志与卡片（原型 graphdb/t3/api.py 等价移植）。
 * 所有交互痕迹只写 t_action_log（append-only），卡片状态完全由事件推导：
 *   card_issue → open；card_consumed → consumed；card_cancelled → cancelled；
 *   expires_at 过期 → expired（惰性判定）。
 * UNIQUE(card_id,event_type) → 1062 幂等（并发双击恰好一方成功）。
 * 另承载 A-01 建档（t_project 自增序号）与 A-03 一次性授权码的日志查询。
 */
public class CardStore {
    public static final int TTL_SEC = 15 * 60;
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final DbConfig cfg;
    private final HikariDataSource ds;       // 平台库：t_action_log（事件日志/卡片/授权码）
    private final HikariDataSource bizDs;    // 业务库：t_project（A-01 建档）；单库形态与 ds 同库
    private final ObjectMapper M = new ObjectMapper();

    public CardStore(DbConfig cfg) {
        this.cfg = cfg;
        this.ds = cfg.dataSource("onto_app", "ONTO_APP_PASSWORD", 6);
        this.bizDs = cfg.bizDataSource("onto_app", "ONTO_APP_PASSWORD", 2);
    }

    /** 携带 SQL errno 的异常（1062 幂等冲突等）。 */
    public static class SqlErr extends RuntimeException {
        public final int errno;

        public SqlErr(int errno, String msg) {
            super(msg);
            this.errno = errno;
        }
    }

    private Connection conn() throws SQLException {
        return ds.getConnection();
    }

    private static String lit(String v) {
        if (v == null) return "NULL";
        String s = v.replace("\\", "\\\\").replace("'", "''");
        return "'" + s + "'";
    }

    private static boolean isDigits(String s) {
        return s != null && !s.isEmpty() && s.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    private void exec(String sql) {
        try (Connection c = conn(); Statement st = c.createStatement()) {
            st.executeUpdate(sql);
        } catch (SQLException e) {
            throw new SqlErr(e.getErrorCode(), e.getMessage());
        }
    }

    // ---------------- 日志（唯一写入口） ----------------

    /** 写一条事件；project 仅纯数字（内部序号）落列，否则 NULL（非法值由调用方写 payload）。 */
    public void log(String trace, String cardId, String actor, String actionId, String project,
                    String event, String outcome, Map<String, Object> payload) {
        String pj = toJson(payload == null ? new LinkedHashMap<>() : payload);
        String pid = isDigits(project) ? project : "NULL";
        String stmt = "INSERT INTO t_action_log (trace_id,card_id,actor,action_id,project_id,"
                + "event_type,outcome,payload,payload_sha) VALUES ("
                + lit(trace) + "," + lit(cardId) + "," + lit(actor) + "," + lit(actionId) + ","
                + pid + "," + lit(event) + "," + lit(outcome) + "," + lit(pj) + "," + lit(sha256(pj)) + ");";
        exec(stmt);
    }

    /** 写入成功返回 true；被唯一约束挡下（同卡同类事件已存在）返回 false。 */
    public boolean logTry(String trace, String cardId, String actor, String actionId, String project,
                          String event, String outcome, Map<String, Object> payload) {
        try {
            log(trace, cardId, actor, actionId, project, event, outcome, payload);
            return true;
        } catch (SqlErr e) {
            if (e.errno == 1062) return false;
            throw e;
        }
    }

    // ---------------- 卡片（状态由事件推导） ----------------

    public static class OpenCard {
        public String cardId, expiresAt;
    }

    public OpenCard cardOpen(String trace, String actor, String actionId, String project, String mode,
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
        log(trace, oc.cardId, actor, actionId, project, "card_issue", "pending", payload);
        return oc;
    }

    public static class CardInfo {
        public Map<String, Object> payload;
        public String ts, actionId, project, actor;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMap(String s) {
        if (s == null || s.isEmpty() || "NULL".equals(s)) return new LinkedHashMap<>();
        try {
            return M.readValue(s, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    public CardInfo cardInfo(String cardId) {
        if (cardId == null) return null;
        String sql = "SELECT payload, DATE_FORMAT(ts,'%Y-%m-%d %H:%i:%s'), action_id, project_id, actor "
                + "FROM t_action_log WHERE card_id=" + lit(cardId)
                + " AND event_type='card_issue' LIMIT 1";
        try (Connection c = conn(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            if (!rs.next()) return null;
            CardInfo ci = new CardInfo();
            ci.payload = parseMap(rs.getString(1));
            ci.ts = rs.getString(2);
            ci.actionId = rs.getString(3);
            long pid = rs.getLong(4);
            ci.project = rs.wasNull() ? "" : String.valueOf(pid);
            ci.actor = rs.getString(5);
            return ci;
        } catch (SQLException e) {
            throw new SqlErr(e.getErrorCode(), e.getMessage());
        }
    }

    /** 卡片生命周期状态（事件侧）：consumed / cancelled / open / missing。 */
    public String cardEventState(String cardId) {
        if (cardId == null) return "missing";
        String sql = "SELECT event_type FROM t_action_log WHERE card_id=" + lit(cardId)
                + " AND event_type IN ('card_consumed','card_cancelled','card_issue')";
        Set<String> types = new HashSet<>();
        try (Connection c = conn(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) types.add(rs.getString(1));
        } catch (SQLException e) {
            throw new SqlErr(e.getErrorCode(), e.getMessage());
        }
        if (types.contains("card_consumed")) return "consumed";
        if (types.contains("card_cancelled")) return "cancelled";
        if (types.contains("card_issue")) return "open";
        return "missing";
    }

    private static Set<String> marks(String raw) {
        Set<String> out = new HashSet<>();
        if (raw == null || raw.isEmpty() || "NULL".equals(raw)) return out;
        for (String x : raw.split(",")) if (!x.isEmpty()) out.add(x);
        return out;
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
        if (marks.contains("card_consumed")) state = "consumed";
        else if (marks.contains("card_cancelled")) state = "cancelled";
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
    public Map<String, Object> cardView(String cardId, Spec spec) {
        CardInfo info = cardInfo(cardId);
        if (info == null) return null;
        String sql = "SELECT GROUP_CONCAT(DISTINCT event_type) FROM t_action_log WHERE card_id="
                + lit(cardId) + " AND event_type IN ('card_consumed','card_cancelled')";
        Set<String> marks = new HashSet<>();
        try (Connection c = conn(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            if (rs.next()) marks = marks(rs.getString(1));
        } catch (SQLException e) {
            throw new SqlErr(e.getErrorCode(), e.getMessage());
        }
        return buildView(cardId, info.actor, info.actionId, info.project, info.payload, marks, spec);
    }

    /** 卡片列表：一次查询取全部 issue + 生命周期标记，不逐卡回查。 */
    public List<Map<String, Object>> listCards(String actor, String state, int limit, Spec spec) {
        String where = "i.event_type='card_issue' AND i.card_id IS NOT NULL";
        if (actor != null && !actor.isEmpty()) where += " AND i.actor=" + lit(actor);
        String sql = "SELECT i.card_id, i.actor, i.action_id, i.project_id, i.payload, "
                + "(SELECT GROUP_CONCAT(DISTINCT c.event_type) FROM t_action_log c "
                + " WHERE c.card_id=i.card_id AND c.event_type IN ('card_consumed','card_cancelled')) "
                + "FROM t_action_log i WHERE " + where + " ORDER BY i.log_id DESC LIMIT 100";
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = conn(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                String cid = rs.getString(1);
                String actorRow = rs.getString(2);
                String aid = rs.getString(3);
                long pid = rs.getLong(4);
                String project = rs.wasNull() ? "" : String.valueOf(pid);
                Map<String, Object> pl = parseMap(rs.getString(5));
                Set<String> mk = marks(rs.getString(6));
                Map<String, Object> v = buildView(cid, actorRow, aid, project, pl, mk, spec);
                if (state != null && !state.isEmpty() && !"all".equals(state)
                        && !state.equals(v.get("state"))) continue;
                out.add(v);
                if (out.size() >= limit) break;
            }
        } catch (SQLException e) {
            throw new SqlErr(e.getErrorCode(), e.getMessage());
        }
        return out;
    }

    /** /log/{cardId}：按 log_id 还原事件轨迹。 */
    public List<Map<String, Object>> logEvents(String cardId) {
        String sql = "SELECT DATE_FORMAT(ts,'%Y-%m-%d %H:%i:%s'), event_type, outcome, actor, payload "
                + "FROM t_action_log WHERE card_id=" + lit(cardId) + " ORDER BY log_id";
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = conn(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("ts", rs.getString(1));
                e.put("event", rs.getString(2));
                e.put("outcome", rs.getString(3));
                e.put("actor", rs.getString(4));
                e.put("payload", parseMap(rs.getString(5)));
                out.add(e);
            }
        } catch (SQLException e) {
            throw new SqlErr(e.getErrorCode(), e.getMessage());
        }
        return out;
    }

    public long countLogRows() {
        try (Connection c = conn(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM t_action_log")) {
            return rs.next() ? rs.getLong(1) : 0L;
        } catch (SQLException e) {
            throw new SqlErr(e.getErrorCode(), e.getMessage());
        }
    }

    // ---------------- 授权码（A-03 duty） ----------------

    public static class AuthIssue {
        public boolean ok;
        public String code, errCode, reason;
        public int status = 200;
    }

    public AuthIssue issueAuthCode(String trace, List<String> roles, String project, String code, String actor) {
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
        log(trace, null, actor, "A-03", project, "auth_code_issue", "pass", payload);
        r.ok = true;
        r.code = code;
        return r;
    }

    public boolean authCodeValid(String code, String project) {
        if (code == null || code.isEmpty() || project == null || project.isEmpty()) return false;
        String issueSql = "SELECT payload FROM t_action_log WHERE event_type='auth_code_issue' "
                + "AND project_id=" + lit(project);
        boolean hit = false;
        try (Connection c = conn(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(issueSql)) {
            while (rs.next()) {
                Object cobj = parseMap(rs.getString(1)).get("code");
                if (cobj != null && code.equals(String.valueOf(cobj))) {
                    hit = true;
                    break;
                }
            }
        } catch (SQLException e) {
            throw new SqlErr(e.getErrorCode(), e.getMessage());
        }
        if (!hit) return false;
        String usedSql = "SELECT COUNT(*) FROM t_action_log WHERE event_type='auth_code_used' "
                + "AND project_id=" + lit(project) + " AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.code'))="
                + lit(code);
        try (Connection c = conn(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(usedSql)) {
            long n = rs.next() ? rs.getLong(1) : 0L;
            return n == 0;
        } catch (SQLException e) {
            throw new SqlErr(e.getErrorCode(), e.getMessage());
        }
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
        // A-01 建档写业务库（分库后 t_project 在 pmg）；事件日志仍写平台库——两库弱一致，靠 trace_id 幂等补写。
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

    // ---------------- 工具 ----------------

    private String toJson(Object o) {
        try {
            return M.writeValueAsString(o);
        } catch (Exception e) {
            throw new RuntimeException("JSON 序列化失败", e);
        }
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = md.digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
