package org.onto.action;

import org.onto.common.DbConfig;

import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 卡片状态机（design §7.1）：状态由 t_action_log 事件推导，不读状态字段。
 * card_issue → open；card_consumed → consumed；card_cancelled → cancelled；TTL 900s→expired。
 * UNIQUE(card_id,event_type) → 1062 幂等（并发双击仅一方成功）。
 */
public class CardStore {
    private static final int TTL_SEC = 900;
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final DbConfig cfg;

    public CardStore(DbConfig cfg) {
        this.cfg = cfg;
        try {
            Class.forName("org.mariadb.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            throw new RuntimeException("MariaDB driver missing", e);
        }
    }

    private Connection conn() throws SQLException {
        return DriverManager.getConnection(cfg.govJdbcUrl(), "onto_app", cfg.require("ONTO_APP_PASSWORD"));
    }

    /** 生成 26 位 card_id（C + 25 hex）。 */
    public static String newCardId() {
        return "C" + UUID.randomUUID().toString().replace("-", "").substring(0, 25).toUpperCase();
    }

    /** 出卡：写 card_issue 事件；1062 时返回 null（幂等）。 */
    public boolean issue(String traceId, String cardId, String actor, String actionId,
                         String projectId, Map<String, Object> payload) {
        String expires = LocalDateTime.now().plusSeconds(TTL_SEC).format(FMT);
        Map<String, Object> p = new LinkedHashMap<>(payload);
        p.put("expires_at", expires);
        p.put("ttl", TTL_SEC);
        String json = JsonEnvelopeLocal.toJson(p);
        String sql = "INSERT INTO onto.t_action_log (trace_id,card_id,actor,action_id,project_id,"
                + "event_type,outcome,payload,payload_sha) VALUES (?,?,?,?,?,?,?,?,?)";
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, traceId);
            ps.setString(2, cardId);
            ps.setString(3, actor);
            ps.setString(4, actionId);
            ps.setObject(5, projectId == null || projectId.isEmpty() ? null : Long.parseLong(projectId));
            ps.setString(6, "card_issue");
            ps.setString(7, "pending");
            ps.setString(8, json);
            ps.setString(9, sha256(json));
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            if (e.getErrorCode() == 1062) return false;
            throw new RuntimeException("card_issue failed: " + e.getMessage(), e);
        }
    }

    /** 写消费/取消事件；1062 → false（幂等，并发双击仅一方成功）。 */
    public boolean consume(String traceId, String cardId, String actor, String actionId,
                           String projectId, String eventType, String outcome, Map<String, Object> payload) {
        String json = JsonEnvelopeLocal.toJson(payload == null ? Collections.emptyMap() : payload);
        String sql = "INSERT INTO onto.t_action_log (trace_id,card_id,actor,action_id,project_id,"
                + "event_type,outcome,payload,payload_sha) VALUES (?,?,?,?,?,?,?,?,?)";
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, traceId);
            ps.setString(2, cardId);
            ps.setString(3, actor);
            ps.setString(4, actionId);
            ps.setObject(5, projectId == null || projectId.isEmpty() ? null : Long.parseLong(projectId));
            ps.setString(6, eventType);
            ps.setString(7, outcome);
            ps.setString(8, json);
            ps.setString(9, sha256(json));
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            if (e.getErrorCode() == 1062) return false;
            throw new RuntimeException(eventType + " failed: " + e.getMessage(), e);
        }
    }

    /** 卡片信息（出卡事件）。 */
    public Map<String, Object> cardInfo(String cardId) {
        String sql = "SELECT card_id,actor,action_id,project_id,payload FROM onto.t_action_log "
                + "WHERE card_id=? AND event_type='card_issue' LIMIT 1";
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, cardId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("cardId", rs.getString(1));
                m.put("actor", rs.getString(2));
                m.put("actionId", rs.getString(3));
                long pid = rs.getLong(4);
                m.put("projectId", rs.wasNull() ? null : pid);
                m.put("payload", JsonEnvelopeLocal.parse(rs.getString(5)));
                return m;
            }
        } catch (SQLException e) {
            throw new RuntimeException("card_info failed: " + e.getMessage(), e);
        }
    }

    /** 卡片状态：open / consumed / cancelled / expired / none。 */
    public String cardState(String cardId) {
        Map<String, Object> info = cardInfo(cardId);
        if (info == null) return "none";
        String sql = "SELECT event_type FROM onto.t_action_log WHERE card_id=? "
                + "AND event_type IN ('card_consumed','card_cancelled')";
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, cardId);
            Set<String> ev = new HashSet<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) ev.add(rs.getString(1));
            }
            if (ev.contains("card_consumed")) return "consumed";
            if (ev.contains("card_cancelled")) return "cancelled";
            Object exp = ((Map<?, ?>) info.get("payload")).get("expires_at");
            if (exp != null && LocalDateTime.now().isAfter(LocalDateTime.parse(String.valueOf(exp), FMT))) {
                return "expired";
            }
            return "open";
        } catch (SQLException e) {
            throw new RuntimeException("card_state failed: " + e.getMessage(), e);
        }
    }

    /** 开放卡列表（按 actor/state 过滤）。 */
    public List<Map<String, Object>> cards(String actor, String state) {
        // 取所有出卡事件，逐卡推导状态（与现网口径一致，卡量小）
        String sql = "SELECT card_id,actor,action_id,project_id,payload FROM onto.t_action_log "
                + "WHERE event_type='card_issue'" + (actor == null ? "" : " AND actor=?")
                + " ORDER BY ts DESC LIMIT 200";
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(sql)) {
            if (actor != null) ps.setString(1, actor);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String cid = rs.getString(1);
                    String st = cardState(cid);
                    if (state != null && !"all".equals(state) && !state.equals(st)) continue;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("cardId", cid);
                    m.put("actor", rs.getString(2));
                    m.put("actionId", rs.getString(3));
                    m.put("state", st);
                    m.put("expiresAt", ((Map<?, ?>) JsonEnvelopeLocal.parse(rs.getString(5))).get("expires_at"));
                    out.add(m);
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("cards failed: " + e.getMessage(), e);
        }
        return out;
    }

    private static String sha256(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] b = md.digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** 极简 JSON 工具（避免模块间依赖 ObjectMapper 的重复封装）。 */
    static final class JsonEnvelopeLocal {
        private static final com.fasterxml.jackson.databind.ObjectMapper M =
                new com.fasterxml.jackson.databind.ObjectMapper();

        static String toJson(Object o) {
            try { return M.writeValueAsString(o); }
            catch (Exception e) { throw new RuntimeException(e); }
        }

        @SuppressWarnings("unchecked")
        static Map<String, Object> parse(String s) {
            if (s == null || s.isEmpty()) return new LinkedHashMap<>();
            try { return M.readValue(s, Map.class); }
            catch (Exception e) { return new LinkedHashMap<>(); }
        }
    }
}
