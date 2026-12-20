package org.onto.ext;

import org.onto.common.DbConfig;

import java.math.BigDecimal;
import java.sql.*;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * t_ext_fact 访问（T3-5b）：REPLACE INTO upsert（幂等键 idem_key），权威回执 authoritative。
 * 主键 (domain, project_id)；四域共享一张表。中文 UTF-8 原样存取。
 * 口径对齐原型 graphdb/t3/ext_services.py（fetch/_receipt/_upsert）。
 */
public class ExtStore {
    private final DbConfig cfg;

    public ExtStore(DbConfig cfg) {
        this.cfg = cfg;
        try { Class.forName("org.mariadb.jdbc.Driver"); }
        catch (ClassNotFoundException e) { throw new RuntimeException(e); }
    }

    private Connection conn() throws SQLException {
        return DriverManager.getConnection(cfg.govJdbcUrl(), "onto_app", cfg.require("ONTO_APP_PASSWORD"));
    }

    /** 读权威事实行；projectId 非内部序号格式返回 null。 */
    public Map<String, Object> fetch(String domain, String projectId) {
        if (projectId == null || !projectId.matches("^\\d{1,20}$")) return null;
        String sql = "SELECT domain,project_id,project_code,state,onto_state,amount,biz_date,doc_no,"
                + "bank_ref,conclusion,ver,idem_key,receipt_no FROM onto.t_ext_fact "
                + "WHERE domain=? AND project_id=?";
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, domain);
            ps.setLong(2, Long.parseLong(projectId));
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("domain", rs.getString(1));
                m.put("projectId", rs.getLong(2));
                m.put("projectCode", rs.getString(3));
                m.put("state", rs.getString(4));
                m.put("ontoState", rs.getString(5));
                java.math.BigDecimal amt = rs.getBigDecimal(6);
                m.put("amount", amt == null ? null : amt.doubleValue());
                java.sql.Date d = rs.getDate(7);
                m.put("date", d == null ? null : d.toString());
                m.put("docNo", rs.getString(8));
                m.put("bankRef", rs.getString(9));
                m.put("conclusion", rs.getString(10));
                m.put("version", rs.getInt(11));
                m.put("idemKey", rs.getString(12));
                m.put("receiptNo", rs.getString(13));
                return m;
            }
        } catch (SQLException e) {
            throw new RuntimeException("fetch failed: " + e.getMessage(), e);
        }
    }

    /** upsert 一行事实（双精度金额入口，保留给历史调用方）。 */
    public void upsert(String domain, long projectId, String projectCode, String state,
                       String ontoState, Double amount, String bizDate, String docNo,
                       String bankRef, String conclusion, int ver, String idemKey, String receiptNo) {
        write(domain, projectId, projectCode, state, ontoState,
                amount == null ? null : BigDecimal.valueOf(amount), bizDate, docNo,
                bankRef, conclusion, ver, idemKey, receiptNo);
    }

    /** upsert 一行事实（REPLACE INTO，幂等键 idem_key 由调用方控制）。 */
    public void write(String domain, long projectId, String projectCode, String state,
                      String ontoState, BigDecimal amount, String bizDate, String docNo,
                      String bankRef, String conclusion, int ver, String idemKey, String receiptNo) {
        String sql = "REPLACE INTO onto.t_ext_fact (domain,project_id,project_code,state,onto_state,"
                + "amount,biz_date,doc_no,bank_ref,conclusion,ver,idem_key,receipt_no) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, domain);
            ps.setLong(2, projectId);
            ps.setString(3, projectCode);
            ps.setString(4, state);
            ps.setString(5, ontoState);
            if (amount == null) ps.setNull(6, Types.DECIMAL); else ps.setBigDecimal(6, amount);
            ps.setString(7, bizDate);
            ps.setString(8, docNo);
            ps.setString(9, bankRef);
            ps.setString(10, conclusion);
            ps.setInt(11, ver);
            ps.setString(12, idemKey);
            ps.setString(13, receiptNo);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("upsert failed: " + e.getMessage(), e);
        }
    }

    /** 权威回执（字段与 svc-ext-* 一致；receivedAt 到秒）。 */
    public static Map<String, Object> receipt(String domain, String system, String projectId,
                                              Map<String, Object> row, boolean replayed) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("receiptId", row.get("receiptNo"));
        m.put("status", "applied");
        Map<String, Object> auth = new LinkedHashMap<>();
        auth.put("system", system);
        auth.put("domain", domain);
        auth.put("projectId", Long.parseLong(projectId));
        auth.put("projectCode", row.get("projectCode"));
        auth.put("state", row.get("state"));
        auth.put("ontoState", row.get("ontoState"));
        auth.put("amount", row.get("amount"));
        auth.put("date", row.get("date"));
        auth.put("docNo", row.get("docNo"));
        auth.put("bankRef", row.get("bankRef"));
        auth.put("conclusion", row.get("conclusion"));
        auth.put("version", row.get("version"));
        m.put("authoritative", auth);
        Map<String, Object> echo = new LinkedHashMap<>();
        echo.put("idempotencyKey", row.get("idemKey"));
        echo.put("replayed", replayed);
        m.put("echo", echo);
        m.put("receivedAt", OffsetDateTime.now(ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        return m;
    }
}
