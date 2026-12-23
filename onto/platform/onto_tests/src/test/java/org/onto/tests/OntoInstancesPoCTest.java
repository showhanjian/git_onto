package org.onto.tests;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T4-1c onto_instances PoC 15 项（迁移自 graphdb/t2/run_cases.py：C1–C14 + C9b，1:1 语义）。
 * 连真实 onto_instances :7302 → Ontop :8080 / Fuseki :3030，审计落 t_query_log。
 */
class OntoInstancesPoCTest {

    private static final String OWNER_ID = "u-owner01";
    private static final String OWNER_TOK = "jti-owner01-a1b2c3";   // role-A
    private static final String MGR_ID = "u-manager01";
    private static final String MGR_TOK = "jti-mgr01-d4e5f6";       // role-B
    private static final String SYS_ID = "u-system01";
    private static final String SYS_TOK = "jti-system01-test";      // role-system（A-14 未许可）

    private static JsonNode templates() {
        try {
            return T.M.readTree(T.readRepo("graphdb/t2/templates.json")).path("examples");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String ex(String name, Map<String, String> repl) {
        String q = templates().path(name).path("sparql").asText();
        if (!repl.containsKey("limit")) q = q.replace("{{limit}}", "200");
        for (Map.Entry<String, String> e : repl.entrySet()) {
            q = q.replace("{{" + e.getKey() + "}}", e.getValue());
        }
        return q;
    }

    private static T.Res ask(String userId, String token, String sparql) {
        return T.post(T.T2, "/onto/instances", Map.of("sparql", sparql, "operatorId", userId, "tokenJti", token));
    }

    private static List<Map<String, Object>> auditRows(String regNo) {
        return T.rows("SELECT seq, event_type, template_id, decision, deny_reason, http_status, row_count, sparql_final "
                + "FROM t_query_log WHERE request_id='" + regNo + "' ORDER BY seq");
    }

    private static long badChainRows(String table) {
        // MySQL 5.7 无窗口函数（LAG/OVER）：用按 seq 的相关子查询取前一行 row_hash 校验链衔接
        String q = "SELECT COUNT(*) FROM ("
                + "SELECT q.seq, "
                + "(q.row_hash = SHA2(CONCAT_WS('|', q.prev_hash, q.event_type, q.request_id, q.user_id, q.role, "
                + "COALESCE(q.template_id,''), COALESCE(q.slots_json,''), COALESCE(q.sparql_final,''), "
                + "COALESCE(q.decision,''), COALESCE(q.row_count,''), "
                + "DATE_FORMAT(q.created_at,'%Y-%m-%d %H:%i:%s.%f')),256)) AS hash_ok, "
                + "(q.prev_hash = COALESCE((SELECT p.row_hash FROM " + table + " p WHERE p.seq < q.seq "
                + "ORDER BY p.seq DESC LIMIT 1), REPEAT('0',64))) AS link_ok "
                + "FROM " + table + " q) x WHERE hash_ok<>1 OR link_ok<>1";
        return Long.parseLong(T.scalar(q));
    }

    // ---------------------------------------------------------------- C1 role-A 金额阈值查询
    @Test
    void c1_roleAThresholdQuery() {
        T.Res r = ask(OWNER_ID, OWNER_TOK, ex("E01_amount_threshold", Map.of("threshold", "1000000")));
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals(2, r.integer("rowCount"), "应命中 2 个超 100 万项目: " + r.raw());
        JsonNode rows = r.body().path("rows");
        assertTrue(rows.path(0).has("code") && rows.path(0).has("amt") && rows.path(0).has("name"),
                "行缺字段: " + rows.path(0));
        List<Map<String, Object>> a = auditRows(r.str("regNo"));
        assertEquals(1, a.size(), "审计应 1 行: " + a);
        assertEquals("allow", a.get(0).get("decision"));
        assertEquals(2, ((Number) a.get(0).get("row_count")).intValue());
        assertEquals("RAW_SPARQL", a.get(0).get("template_id"));
    }

    // ---------------------------------------------------------------- C2 role-B 单项目详情
    @Test
    void c2_roleBProjectDetail() {
        T.Res r = ask(MGR_ID, MGR_TOK, ex("E02_project_detail", Map.of("project_code", "260385-6")));
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals(1, r.integer("rowCount"), "应返回 1 行: " + r.raw());
        assertEquals("260385-6", r.body().path("rows").path(0).path("code").asText());
    }

    // ---------------------------------------------------------------- C3 非许可角色被拒
    @Test
    void c3_nonPermittedRoleDenied() {
        T.Res r = ask(SYS_ID, SYS_TOK, ex("E01_amount_threshold", Map.of("threshold", "0")));
        assertEquals(403, r.status(), "body=" + r.raw());
        assertEquals("no_permission", r.str("code"));
        List<Map<String, Object>> a = auditRows(r.str("regNo"));
        assertEquals(1, a.size(), "拒绝也要留痕（单条 result 行）: " + a);
        assertEquals("deny", a.get(0).get("decision"));
        assertEquals(403, ((Number) a.get(0).get("http_status")).intValue());
    }

    // ---------------------------------------------------------------- C4 未认证（伪造令牌）
    @Test
    void c4_forgedToken401() {
        T.Res r = ask(OWNER_ID, "jti-forged-000", ex("E01_amount_threshold", Map.of("threshold", "0")));
        assertEquals(401, r.status(), "body=" + r.raw());
        assertEquals("unauthorized", r.str("code"), "raw=" + r.raw());
        assertFalse(r.str("regNo") == null || r.str("regNo").isEmpty(), "401 也应带 regNo");
        List<Map<String, Object>> a = auditRows(r.str("regNo"));
        assertEquals(1, a.size(), "审计跟踪 result 行应留痕: " + a);
        assertEquals("deny", a.get(0).get("decision"));
    }

    // ---------------------------------------------------------------- C5 审计跟踪形状
    @Test
    void c5_deniedAuditSingleResultRow() {
        T.Res r = ask(OWNER_ID, "jti-forged-000", ex("E01_amount_threshold", Map.of("threshold", "0")));
        assertEquals(401, r.status());
        List<Map<String, Object>> a = auditRows(r.str("regNo"));
        assertEquals(1, a.size(), "拒绝请求仅 1 条 result 行（无事前 register 行）: " + a);
        assertEquals("result", a.get(0).get("event_type"));
        assertEquals("deny", a.get(0).get("decision"));
        assertEquals("RAW_SPARQL", a.get(0).get("template_id"));
    }

    // ---------------------------------------------------------------- C6 只读账号
    @Test
    void c6_readOnlyAccountCannotWriteBusinessData() throws Exception {
        try (Connection c = T.connAs("onto_ro", "ONTO_RO_PASSWORD");
             Statement st = c.createStatement()) {
            // 正向：只读账号可查
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM t_project")) {
                assertTrue(rs.next() && rs.getInt(1) > 0, "onto_ro 应可读业务表");
            }
            // 负向：改业务数据被拒（1142）
            SQLException err = assertThrows(SQLException.class,
                    () -> st.executeUpdate("UPDATE t_project SET project_name='X' WHERE project_code='260385-6'"));
            assertEquals(1142, err.getErrorCode(), "应命中 1142 权限拒: " + err.getMessage());
            assertTrue(err.getMessage().toUpperCase().contains("DENIED"), err.getMessage());
        }
    }

    // ---------------------------------------------------------------- C7 审计不可改
    @Test
    void c7_auditImmutableEvenForRoot() {
        String u = T.sqlError("UPDATE t_query_log SET intent_text='tampered' WHERE seq=1");
        String d = T.sqlError("DELETE FROM t_query_log WHERE seq=1");
        assertTrue(u != null && u.contains("AUDIT_APPEND_ONLY"), "UPDATE 应被触发器拒绝: " + u);
        assertTrue(d != null && d.contains("AUDIT_APPEND_ONLY"), "DELETE 应被触发器拒绝: " + d);
    }

    // ---------------------------------------------------------------- C8 哈希链自校验
    @Test
    void c8_hashChainSelfVerify() {
        long total = Long.parseLong(T.scalar("SELECT COUNT(*) FROM t_query_log"));
        assertTrue(total > 0, "审计表为空");
        assertEquals(0, badChainRows("t_query_log"), "审计链存在断点/哈希不一致");
        assertEquals(T.scalar("SELECT last_seq FROM t_audit_head WHERE id=1"),
                T.scalar("SELECT MAX(seq) FROM t_query_log"), "链头 last_seq 与表尾不一致");
        assertEquals(T.scalar("SELECT last_hash FROM t_audit_head WHERE id=1"),
                T.scalar("SELECT row_hash FROM t_query_log ORDER BY seq DESC LIMIT 1"), "链头 last_hash 不一致");
    }

    // ---------------------------------------------------------------- C9 审计通道下线（管理者被拒）
    @Test
    void c9_auditChannelRetiredManagerDenied() {
        // 现役 role-A / role-B 均无审计权限（can_audit=0）；审计员角色已随身份统一下线
        assertEquals("0", T.scalar("SELECT CAST(can_audit AS CHAR) FROM t_query_role WHERE role='role-B'"));
        assertEquals("0", T.scalar("SELECT CAST(can_audit AS CHAR) FROM t_query_role WHERE role='role-A'"));
        assertEquals("0", T.scalar("SELECT COUNT(*) FROM t_user_token WHERE role='role-auditor' AND status='active'"));
        // 已停用的审计员令牌不能进入任何查询通道（统一身份解析 401）
        T.Res r = ask("u-audit01", "jti-audit01-j1k2l3", "SELECT ?s WHERE { ?s ?p ?o } LIMIT 1");
        assertEquals(401, r.status(), "body=" + r.raw());
        assertEquals("unauthorized", r.str("code"));
    }

    // ---------------------------------------------------------------- C9b 审计数据仅审计只读账号可查
    @Test
    void c9b_auditDataOnlyViaAuditAccount() throws Exception {
        // 服务侧账号（治理 / 业务只读）均不能读审计表
        for (String[] acc : new String[][]{{"onto_gov_app", "ONTO_GOV_APP_PASSWORD"}, {"onto_ro", "ONTO_RO_PASSWORD"}}) {
            try (Connection c = T.connAs(acc[0], acc[1]); Statement st = c.createStatement()) {
                SQLException err = assertThrows(SQLException.class,
                        () -> st.executeQuery("SELECT COUNT(*) FROM t_query_log"));
                assertEquals(1142, err.getErrorCode(), acc[0] + " 不应可读审计表: " + err.getMessage());
            }
        }
        // 审计只读账号可查
        try (Connection c = T.connAs("onto_audit_app", "ONTO_AUDIT_APP_PASSWORD");
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM t_query_log")) {
            assertTrue(rs.next() && rs.getInt(1) > 0, "onto_audit_app 应可读审计表");
        }
        // 应用面不暴露审计通道路由
        T.Res r = T.post(T.T2, "/audit", Map.of("targetReg", "x", "limit", 5));
        assertEquals(404, r.status(), "不应存在审计通道路由: " + r.raw());
    }

    // ---------------------------------------------------------------- C10 范围开关 fail-closed
    @Test
    void c10_scopeModeFailClosed() {
        String q = ex("E01_amount_threshold", Map.of("threshold", "0"));
        T.sql("UPDATE t_gate_config SET cfg_value='on' WHERE cfg_key='scope_mode'");
        try {
            T.Res r = ask(OWNER_ID, OWNER_TOK, q);
            assertEquals(403, r.status(), "范围开关打开应拒绝: " + r.raw());
            assertEquals("no_permission", r.str("code"));
            assertTrue(r.str("detail") != null && r.str("detail").contains("scope_unsupported:free_sparql"),
                    "detail=" + r.str("detail"));
            List<Map<String, Object>> a = auditRows(r.str("regNo"));
            assertEquals(1, a.size(), "拒绝也留痕: " + a);
            assertEquals("deny", a.get(0).get("decision"));
            assertTrue(String.valueOf(a.get(0).get("deny_reason")).contains("scope_unsupported"));
        } finally {
            T.sql("UPDATE t_gate_config SET cfg_value='off' WHERE cfg_key='scope_mode'");
        }
        // 恢复 off 后全量可见 + 留痕
        T.Res ok = ask(OWNER_ID, OWNER_TOK, q);
        assertEquals(200, ok.status(), "恢复 off 后应放行: " + ok.raw());
    }

    // ---------------------------------------------------------------- C11 写语句被拒
    @Test
    void c11_updateStatementRejected() {
        T.Res r = ask(OWNER_ID, OWNER_TOK, "DELETE WHERE { ?s ?p ?o }");
        assertEquals(400, r.status(), "body=" + r.raw());
        assertEquals("query_not_select", r.str("code"));
        List<Map<String, Object>> a = auditRows(r.str("regNo"));
        assertEquals(1, a.size(), "写语句拒绝也要留痕: " + a);
        assertEquals("deny", a.get(0).get("decision"));
    }

    // ---------------------------------------------------------------- C12 自动补 LIMIT 200
    @Test
    void c12_autoLimitInjected() {
        String q = "PREFIX : <http://example.org/pmg#>\n"
                + "SELECT ?code WHERE { ?p a :Project ; :projectCode ?code }";
        T.Res r = ask(OWNER_ID, OWNER_TOK, q);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertTrue(r.integer("rowCount") > 0, "应有结果");
        List<Map<String, Object>> a = auditRows(r.str("regNo"));
        assertEquals(1, a.size());
        String fin = String.valueOf(a.get(0).get("sparql_final")).strip().toUpperCase();
        assertTrue(fin.endsWith("LIMIT 200"), "自动补上限应落到实际执行串: " + fin);
    }

    // ---------------------------------------------------------------- C13 篡改检测（副本表，不动真审计表）
    @Test
    void c13_tamperDetectedOnCopy() {
        try {
            T.sql("DROP TABLE IF EXISTS t_query_log_demo");
            T.sql("CREATE TABLE t_query_log_demo AS SELECT * FROM t_query_log");
            T.sql("ALTER TABLE t_query_log_demo ADD PRIMARY KEY (seq)");
            assertTrue(Long.parseLong(T.scalar("SELECT COUNT(*) FROM t_query_log_demo")) > 2, "副本表行数不足");
            assertEquals(0, badChainRows("t_query_log_demo"), "副本表本身应通过校验");
            T.sql("UPDATE t_query_log_demo SET sparql_final='PREFIX : <x> SELECT * WHERE {?s ?p ?o}' WHERE seq=2");
            assertTrue(badChainRows("t_query_log_demo") >= 1, "改一行即应检出 hash_ok=0");
        } finally {
            T.sql("DROP TABLE IF EXISTS t_query_log_demo");
        }
    }

    // ---------------------------------------------------------------- C14 绕过路径（直连数据虚拟化端点无鉴权）
    @Test
    void c14_directEndpointBypass() throws Exception {
        String query = "SELECT (COUNT(*) AS ?n) WHERE { ?s a <http://example.org/pmg#Project> }";
        String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
        // 新架构虚拟图由 Ontop :8080/sparql 提供：匿名直连即可取业务实例数，不经任何闸门
        T.Res r = T.get(T.ONTOP, "/sparql?query=" + encoded);
        assertEquals(200, r.status(), "body=" + r.raw());
        String n = r.body().path("results").path("bindings").path(0).path("n").path("value").asText();
        String expect = T.scalar("SELECT COUNT(*) FROM t_project");
        assertEquals(expect, n, "匿名直连 Ontop 即可取全量项目数（无 RBAC）→ 必须 127.0.0.1 绑定 + 网络隔离");
        // 定义库 Fuseki 同样匿名可读（只存本体定义，不含业务实例）
        T.Res f = T.get(T.FUSEKI, "/onto_def/sparql?query=" + URLEncoder.encode(
                "SELECT (COUNT(*) AS ?n) WHERE { ?s ?p ?o }", StandardCharsets.UTF_8));
        assertEquals(200, f.status(), "Fuseki 匿名可达: " + f.raw());
        assertTrue(Integer.parseInt(f.body().path("results").path("bindings").path(0).path("n").path("value").asText()) > 0,
                "定义库匿名可读");
    }
}
