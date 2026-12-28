package org.onto.ext;

import com.alibaba.druid.pool.DruidDataSource;
import org.onto.common.DbConfig;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 权威业务事实回写（原则：操作本体只做鉴权 / 确认 / 转发 / 审计，业务事实由权威业务系统回写）。
 *
 * <p>本类由外部四域（contract / first / acceptance / final，统一经单端口 :7311/{domain}/ 暴露）在动作通过自身校验后调用，
 * 按本体写入声明（pm:writesProperty / pm:producesEventType / pm:producesVoucherType）在<b>单个事务</b>内
 * 写入业务库 pmg 三表：
 * <ul>
 *   <li>t_project：更新本动作负责的属性（状态 / 里程碑 / 金额 / 日期 / 跟踪）；</li>
 *   <li>t_event：追加一条业务事件（event_no 规则 {projectCode}-E{n:03d}，code 为空用 P{projectId}）；</li>
 *   <li>t_voucher：仅完成动作（A-04 / A-07 / A-10 / A-13）挂载凭证，voucher_no 取完成入参 voucherId（全局唯一），
 *       event_no 为本次完成事件；登记与变更动作不挂票、不换票。</li>
 * </ul>
 *
 * <p>幂等：状态类动作（登记 / 完成 / 作废）以"目标状态已存在"为幂等判据，重复回写直接跳过；
 * 重放请求在 ExtHandler 层由 Idempotency-Key 短路，不进入本类。
 *
 * <p>注意：A-04 / A-10 只翻签约 / 验收状态并推进里程碑，<b>不代建</b>首付 / 尾款组——
 * 原「代建」写法与 A-05 / A-11 的 shape-first-absent / shape-final-absent 前置互斥，已定案去除；
 * 首付组由 A-05 建档、尾款组由 A-11 建档。
 */
public class BizFactWriter {

    private final DruidDataSource ds;

    public BizFactWriter(DbConfig cfg) {
        this.ds = cfg.bizDataSource("pmg_app", "PMG_APP_PASSWORD", 2);
    }

    /**
     * 回写一次动作结果。
     * facts 可空键：amount / date / docNo / trackingInfo / demandDept / workload / projectType /
     * actualMeeting / conclusion / projectName / projectCode / operator。
     */
    public void apply(String domain, String verb, long pid, Map<String, String> facts) {
        Map<String, String> f = facts == null ? new LinkedHashMap<>() : facts;
        try (Connection c = ds.getConnection()) {
            boolean ac = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                applyTx(c, domain, verb, pid, f);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                try {
                    c.rollback();
                } catch (SQLException ignored) {
                }
                throw e;
            } finally {
                c.setAutoCommit(ac);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("回写业务事实失败: " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ 分发

    private void applyTx(Connection c, String domain, String verb, long pid, Map<String, String> f)
            throws SQLException {
        // 权威业务系统只回写已建档项目：不存在则拒绝（不得 500，也不得静默丢事实）
        if (!projectExists(c, pid)) {
            throw new ExtHandler.Reject(409, "project_not_found",
                    "业务库不存在该项目，无法回写业务事实", Map.of("projectId", pid));
        }
        String act = domain + "/" + verb;
        switch (act) {
            case "contract/register" -> a01(c, pid, f);
            case "contract/amend" -> a02(c, pid, f);
            case "contract/void" -> a03(c, pid, f);
            case "contract/confirm" -> a04(c, pid, f);
            case "first/register" -> a05(c, pid, f);
            case "first/amend" -> a06(c, pid, f);
            case "first/confirm" -> a07(c, pid, f);
            case "acceptance/register" -> a08(c, pid, f);
            case "acceptance/amend" -> a09(c, pid, f);
            case "acceptance/confirm" -> a10(c, pid, f);
            case "final/register" -> a11(c, pid, f);
            case "final/amend" -> a12(c, pid, f);
            case "final/confirm" -> a13(c, pid, f);
            default -> {
                // A-14 查询 / 未知路由：不回写
            }
        }
    }

    // ------------------------------------------------------------------ A-01 签约登记

    private void a01(Connection c, long pid, Map<String, String> f) throws SQLException {
        Map<String, Object> cur = row(c, pid, "sign_state");
        if (cur == null) throw new SQLException("project not found: " + pid);
        if (cur.get("sign_state") != null) return; // 幂等：已登记

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        putIf(s, "project_name", f.get("projectName"));
        putIf(s, "project_code", f.get("projectCode"));
        putIf(s, "demand_dept", f.get("demandDept"));
        putIf(s, "workload", dec(f.get("workload")));
        putIf(s, "project_type", f.get("projectType"));
        s.put("milestone", "ms-sign");
        s.put("sign_state", "state-sign-unsigned");
        putIf(s, "sign_amount", dec(f.get("amount")));
        putIf(s, "sign_date", f.get("date"));
        putIf(s, "sign_tracking", f.get("trackingInfo"));
        update(c, pid, s);

        insertEvent(c, pid, "evt-sign", "act-register", f.get("operator"), null,
                kv("signingState", "state-sign-unsigned", "milestone", "ms-sign",
                        "signingAmount", f.get("amount"), "signingDate", f.get("date")));
    }

    // ------------------------------------------------------------------ A-02 签约变更

    private void a02(Connection c, long pid, Map<String, String> f) throws SQLException {
        Map<String, Object> cur = row(c, pid, "sign_amount", "sign_date", "sign_tracking", "sign_state");
        if (cur == null) throw new SQLException("project not found: " + pid);

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        putIf(s, "sign_amount", dec(f.get("amount")));
        putIf(s, "sign_date", f.get("date"));
        putIf(s, "sign_tracking", f.get("trackingInfo"));
        String before = kv("signingAmount", cur.get("sign_amount"), "signingDate", cur.get("sign_date"),
                "signingTracking", cur.get("sign_tracking"));
        if (!s.isEmpty()) update(c, pid, s);
        String after = kv("signingAmount", s.containsKey("sign_amount") ? s.get("sign_amount") : cur.get("sign_amount"),
                "signingDate", s.containsKey("sign_date") ? s.get("sign_date") : cur.get("sign_date"),
                "signingTracking", s.containsKey("sign_tracking") ? s.get("sign_tracking") : cur.get("sign_tracking"));
        insertEvent(c, pid, "evt-sign", "act-modify", f.get("operator"), before, after);
    }

    // ------------------------------------------------------------------ A-03 签约作废

    private void a03(Connection c, long pid, Map<String, String> f) throws SQLException {
        Map<String, Object> cur = row(c, pid, "sign_state", "milestone");
        if (cur == null) throw new SQLException("project not found: " + pid);
        if ("state-sign-void".equals(cur.get("sign_state"))) return; // 幂等

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        s.put("sign_state", "state-sign-void");
        update(c, pid, s);
        insertEvent(c, pid, "evt-sign", "act-void", f.get("operator"),
                kv("signingState", cur.get("sign_state"), "milestone", cur.get("milestone")),
                kv("signingState", "state-sign-void", "milestone", cur.get("milestone")));
    }

    // ------------------------------------------------------------------ A-04 签约完成

    private void a04(Connection c, long pid, Map<String, String> f) throws SQLException {
        Map<String, Object> cur = row(c, pid, "sign_state", "milestone");
        if (cur == null) throw new SQLException("project not found: " + pid);
        if ("state-sign-signed".equals(cur.get("sign_state"))) return; // 幂等

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        s.put("sign_state", "state-sign-signed");
        s.put("milestone", "ms-first");
        putIf(s, "project_code", f.get("projectCode"));
        update(c, pid, s);
        String ev = insertEvent(c, pid, "evt-sign", "act-complete", f.get("operator"),
                kv("signingState", cur.get("sign_state"), "milestone", cur.get("milestone")),
                kv("signingState", "state-sign-signed", "milestone", "ms-first"));
        insertVoucher(c, pid, ev, "vtype-contract", "stage-sign", f.get("operator"), f.get("docNo"));
    }

    // ------------------------------------------------------------------ A-05 首付登记

    private void a05(Connection c, long pid, Map<String, String> f) throws SQLException {
        Map<String, Object> cur = row(c, pid, "first_state");
        if (cur == null) throw new SQLException("project not found: " + pid);
        if (cur.get("first_state") != null) return; // 幂等：已建档

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        s.put("first_state", "state-first-unpaid");
        putIf(s, "first_amount", dec(f.get("amount")));
        putIf(s, "first_date", f.get("date"));
        update(c, pid, s);

        insertEvent(c, pid, "evt-first", "act-register", f.get("operator"), null,
                kv("firstPaymentState", "state-first-unpaid", "firstPaymentAmount", f.get("amount"),
                        "firstPaymentDate", f.get("date")));
    }

    // ------------------------------------------------------------------ A-06 首付变更

    private void a06(Connection c, long pid, Map<String, String> f) throws SQLException {
        amendPayment(c, pid, f, "first", "evt-first");
    }

    // ------------------------------------------------------------------ A-07 首付完成

    private void a07(Connection c, long pid, Map<String, String> f) throws SQLException {
        completePayment(c, pid, f, "first");
    }

    // ------------------------------------------------------------------ A-08 验收登记

    private void a08(Connection c, long pid, Map<String, String> f) throws SQLException {
        Map<String, Object> cur = row(c, pid, "accept_state", "milestone");
        if (cur == null) throw new SQLException("project not found: " + pid);
        if (cur.get("accept_state") != null) return; // 幂等：已建档

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        s.put("milestone", "ms-accept");
        s.put("accept_state", "state-accept-pending");
        putIf(s, "accept_amount", dec(f.get("amount")));
        putIf(s, "accept_date", f.get("date"));
        putIf(s, "actual_meeting", f.get("actualMeeting"));
        putIf(s, "accept_tracking", f.get("trackingInfo"));
        update(c, pid, s);

        insertEvent(c, pid, "evt-accept", "act-register", f.get("operator"), null,
                kv("acceptanceState", "state-accept-pending", "milestone", "ms-accept",
                        "acceptanceAmount", f.get("amount"), "acceptanceDate", f.get("date")));
    }

    // ------------------------------------------------------------------ A-09 验收变更

    private void a09(Connection c, long pid, Map<String, String> f) throws SQLException {
        Map<String, Object> cur = row(c, pid, "accept_amount", "accept_date", "actual_meeting", "accept_tracking");
        if (cur == null) throw new SQLException("project not found: " + pid);

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        putIf(s, "accept_amount", dec(f.get("amount")));
        putIf(s, "accept_date", f.get("date"));
        putIf(s, "actual_meeting", f.get("actualMeeting"));
        putIf(s, "accept_tracking", f.get("trackingInfo"));
        String before = kv("acceptanceAmount", cur.get("accept_amount"), "acceptanceDate", cur.get("accept_date"),
                "actualMeeting", cur.get("actual_meeting"), "acceptanceTracking", cur.get("accept_tracking"));
        if (!s.isEmpty()) update(c, pid, s);
        String after = kv(
                "acceptanceAmount", s.containsKey("accept_amount") ? s.get("accept_amount") : cur.get("accept_amount"),
                "acceptanceDate", s.containsKey("accept_date") ? s.get("accept_date") : cur.get("accept_date"),
                "actualMeeting", s.containsKey("actual_meeting") ? s.get("actual_meeting") : cur.get("actual_meeting"),
                "acceptanceTracking", s.containsKey("accept_tracking") ? s.get("accept_tracking") : cur.get("accept_tracking"));
        insertEvent(c, pid, "evt-accept", "act-modify", f.get("operator"), before, after);
    }

    // ------------------------------------------------------------------ A-10 验收完成

    private void a10(Connection c, long pid, Map<String, String> f) throws SQLException {
        Map<String, Object> cur = row(c, pid, "accept_state", "milestone");
        if (cur == null) throw new SQLException("project not found: " + pid);
        if ("state-accept-passed".equals(cur.get("accept_state"))) return; // 幂等

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        s.put("accept_state", "state-accept-passed");
        s.put("milestone", "ms-final");
        update(c, pid, s);
        String ev = insertEvent(c, pid, "evt-accept", "act-complete", f.get("operator"),
                kv("acceptanceState", cur.get("accept_state"), "milestone", cur.get("milestone")),
                kv("acceptanceState", "state-accept-passed", "milestone", "ms-final"));
        insertVoucher(c, pid, ev, "vtype-acceptance", "stage-accept", f.get("operator"), f.get("docNo"));
    }

    // ------------------------------------------------------------------ A-11 尾款登记

    private void a11(Connection c, long pid, Map<String, String> f) throws SQLException {
        Map<String, Object> cur = row(c, pid, "final_state");
        if (cur == null) throw new SQLException("project not found: " + pid);
        if (cur.get("final_state") != null) return; // 幂等：已建档

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        s.put("final_state", "state-final-unpaid");
        putIf(s, "final_amount", dec(f.get("amount")));
        putIf(s, "final_date", f.get("date"));
        update(c, pid, s);

        insertEvent(c, pid, "evt-final", "act-register", f.get("operator"), null,
                kv("finalPaymentState", "state-final-unpaid", "finalPaymentAmount", f.get("amount"),
                        "finalPaymentDate", f.get("date")));
    }

    // ------------------------------------------------------------------ A-12 尾款变更

    private void a12(Connection c, long pid, Map<String, String> f) throws SQLException {
        amendPayment(c, pid, f, "final", "evt-final");
    }

    // ------------------------------------------------------------------ A-13 尾款完成

    private void a13(Connection c, long pid, Map<String, String> f) throws SQLException {
        completePayment(c, pid, f, "final");
    }

    // ------------------------------------------------------------------ 共用：首付 / 尾款 变更·完成

    private void amendPayment(Connection c, long pid, Map<String, String> f, String group,
                              String evt) throws SQLException {
        String colAmt = group + "_amount", colDate = group + "_date", colState = group + "_state";
        Map<String, Object> cur = row(c, pid, colAmt, colDate, colState);
        if (cur == null) throw new SQLException("project not found: " + pid);

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        putIf(s, colAmt, dec(f.get("amount")));
        putIf(s, colDate, f.get("date"));
        String before = kv(colAmt, cur.get(colAmt), colDate, cur.get(colDate));
        if (!s.isEmpty()) update(c, pid, s);
        String after = kv(colAmt, s.containsKey(colAmt) ? s.get(colAmt) : cur.get(colAmt),
                colDate, s.containsKey(colDate) ? s.get(colDate) : cur.get(colDate));
        insertEvent(c, pid, evt, "act-modify", f.get("operator"), before, after);
    }

    private void completePayment(Connection c, long pid, Map<String, String> f, String group) throws SQLException {
        String colState = group + "_state";
        String evt = "first".equals(group) ? "evt-first" : "evt-final";
        String paid = "first".equals(group) ? "state-first-paid" : "state-final-paid";
        Map<String, Object> cur = row(c, pid, colState);
        if (cur == null) throw new SQLException("project not found: " + pid);
        if (paid.equals(cur.get(colState))) return; // 幂等

        LinkedHashMap<String, Object> s = new LinkedHashMap<>();
        s.put(colState, paid);
        update(c, pid, s);
        String ev = insertEvent(c, pid, evt, "act-complete", f.get("operator"),
                kv(colState, cur.get(colState)), kv(colState, paid));
        if ("first".equals(group)) {
            insertVoucher(c, pid, ev, "vtype-first-invoice", "stage-first", f.get("operator"), f.get("docNo"));
        } else {
            insertVoucher(c, pid, ev, "vtype-final-invoice", "stage-final", f.get("operator"), f.get("docNo"));
        }
    }

    /**
     * 完成动作续跑基线（外部回执缺失时使用）：读取业务库项目在本域的当前状态、编码、金额与日期。
     *
     * <p>迁移 / 历史项目在本平台无登记回执（回执按 user/session/trace 隔离，且迁移前无平台操作留痕），
     * 完成动作（confirm）走外部服务时由 {@code ExtHandler} 调用本方法读取业务库现状，
     * 仅当项目处于本域可完成态时才补种 version=0 的基线并放行，否则维持 409。
     *
     * @return null 表示业务库不存在该项目；否则含 bizState / projectCode / amount / date
     */
    public Map<String, Object> confirmSeed(String domain, long pid) {
        String stateCol, amtCol, dateCol;
        switch (domain) {
            case "contract" -> {
                stateCol = "sign_state";
                amtCol = "sign_amount";
                dateCol = "sign_date";
            }
            case "first" -> {
                stateCol = "first_state";
                amtCol = "first_amount";
                dateCol = "first_date";
            }
            case "acceptance" -> {
                stateCol = "accept_state";
                amtCol = "accept_amount";
                dateCol = "accept_date";
            }
            case "final" -> {
                stateCol = "final_state";
                amtCol = "final_amount";
                dateCol = "final_date";
            }
            default -> {
                return null;
            }
        }
        try (Connection c = ds.getConnection()) {
            Map<String, Object> cur = row(c, pid, stateCol, amtCol, dateCol, "project_code");
            if (cur == null) return null;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("bizState", cur.get(stateCol));
            out.put("projectCode", cur.get("project_code"));
            out.put("amount", cur.get(amtCol));
            Object d = cur.get(dateCol);
            String ds = d == null ? null : String.valueOf(d);
            out.put("date", ds == null ? null : ds.substring(0, Math.min(10, ds.length())));
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException("读取业务库项目状态失败: " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ SQL 工具

    private boolean projectExists(Connection c, long pid) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM t_project WHERE id=?")) {
            ps.setLong(1, pid);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private Map<String, Object> row(Connection c, long pid, String... cols) throws SQLException {        String sql = "SELECT " + String.join(",", cols) + " FROM t_project WHERE id=?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, pid);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Map<String, Object> m = new LinkedHashMap<>();
                for (String col : cols) m.put(col, rs.getObject(col));
                return m;
            }
        }
    }

    private void update(Connection c, long pid, LinkedHashMap<String, Object> sets) throws SQLException {
        if (sets.isEmpty()) return;
        StringBuilder sb = new StringBuilder("UPDATE t_project SET ");
        int i = 0;
        for (String col : sets.keySet()) {
            if (i++ > 0) sb.append(", ");
            sb.append(col).append("=?");
        }
        sb.append(" WHERE id=?");
        try (PreparedStatement ps = c.prepareStatement(sb.toString())) {
            int idx = 1;
            for (Object v : sets.values()) ps.setObject(idx++, v);
            ps.setLong(idx, pid);
            int n = ps.executeUpdate();
            if (n == 0) throw new SQLException("project not found: " + pid);
        }
    }

    private String projectCodeOf(Connection c, long pid) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT project_code FROM t_project WHERE id=?")) {
            ps.setLong(1, pid);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String s = rs.getString(1);
                    return s == null || s.trim().isEmpty() ? null : s.trim();
                }
            }
        }
        return null;
    }

    /** 事件编号：{projectCode 或 P{projectId}}-E{n:03d}，n 按项目自 1 递增。 */
    private String nextEventNo(Connection c, long pid) throws SQLException {
        String code = projectCodeOf(c, pid);
        String prefix = (code == null ? "P" + pid : code) + "-E";
        int n = 1;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(MAX(CAST(SUBSTRING(event_no, ?) AS UNSIGNED)),0) FROM t_event "
                        + "WHERE project_id=? AND event_no LIKE ?")) {
            ps.setInt(1, prefix.length() + 1);
            ps.setLong(2, pid);
            ps.setString(3, prefix + "%");
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) n = rs.getInt(1) + 1;
            }
        }
        String ev = prefix + String.format("%03d", n);
        while (eventExists(c, ev)) {
            n++;
            ev = prefix + String.format("%03d", n);
        }
        return ev;
    }

    private boolean eventExists(Connection c, String eventNo) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM t_event WHERE event_no=?")) {
            ps.setString(1, eventNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private String insertEvent(Connection c, long pid, String eventType, String actionType,
                               String operator, String before, String after) throws SQLException {
        String eventNo = nextEventNo(c, pid);
        String sql = "INSERT INTO t_event (event_no, project_id, event_type, action_type, occurred_at, "
                + "operator_id, before_value, after_value) VALUES (?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, eventNo);
            ps.setLong(2, pid);
            ps.setString(3, eventType);
            ps.setString(4, actionType);
            ps.setString(5, java.time.LocalDateTime.now()
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
            ps.setString(6, operator);
            ps.setString(7, clip(before));
            ps.setString(8, clip(after));
            ps.executeUpdate();
        }
        return eventNo;
    }

    /** 完成动作挂证：voucher_no 取完成入参凭证号（facts.docNo），全局唯一；同一项目同一类型至多 1 张。 */
    private void insertVoucher(Connection c, long pid, String eventNo, String vType,
                               String stage, String operator, String voucherNo) throws SQLException {
        String vno = voucherNo == null ? "" : voucherNo.trim();
        if (vno.isEmpty()) {
            throw new ExtHandler.Reject(400, "param_invalid", "完成动作缺少凭证号 voucherId", Map.of());
        }
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT project_id, voucher_type FROM t_voucher WHERE voucher_no=?")) {
            ps.setString(1, vno);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    if (rs.getLong(1) == pid && vType.equals(rs.getString(2))) {
                        return; // 同项目同类型同号：幂等
                    }
                    throw new ExtHandler.Reject(409, "voucher_conflict",
                            "凭证号已被其他项目或凭证类型占用", Map.of("voucherId", vno));
                }
            }
        }
        deleteVoucher(c, pid, vType);
        String sql = "INSERT INTO t_voucher (voucher_no, project_id, event_no, voucher_type, file_url, "
                + "mime_type, file_name, uploader_id, belongs_stage) VALUES (?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, vno);
            ps.setLong(2, pid);
            ps.setString(3, eventNo);
            ps.setString(4, vType);
            ps.setString(5, "https://docs.example/pmg/" + vno + ".pdf");
            ps.setString(6, "application/pdf");
            ps.setString(7, vno + ".pdf");
            ps.setString(8, operator);
            ps.setString(9, stage);
            ps.executeUpdate();
        }
    }

    private void deleteVoucher(Connection c, long pid, String vType) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "DELETE FROM t_voucher WHERE project_id=? AND voucher_type=?")) {
            ps.setLong(1, pid);
            ps.setString(2, vType);
            ps.executeUpdate();
        }
    }

    // ------------------------------------------------------------------ 小工具

    private static void putIf(Map<String, Object> m, String k, Object v) {
        if (v != null && !"".equals(v)) m.put(k, v);
    }

    private static BigDecimal dec(String v) {
        if (v == null || v.trim().isEmpty()) return null;
        try {
            return new BigDecimal(v.trim()).setScale(2, java.math.RoundingMode.HALF_UP);
        } catch (Exception e) {
            return null;
        }
    }

    private static String kv(Object... pairs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (pairs[i + 1] == null || "".equals(pairs[i + 1])) continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(pairs[i]).append('=').append(pairs[i + 1]);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static String clip(String s) {
        if (s == null) return null;
        return s.length() <= 256 ? s : s.substring(0, 256);
    }
}
