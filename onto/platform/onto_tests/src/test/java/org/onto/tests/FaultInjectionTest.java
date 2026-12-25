package org.onto.tests;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.onto.common.ErrorCode;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * T4-3 故障注入（故障矩阵，真实端点 + 隔离备选实例 + 轻量上游桩）：
 *   t01 停上游（模拟停 Fuseki/Ontop/容器）→ 503 dependency_unavailable，健康检查降级不 500
 *   t02 上游超时（慢响应桩 + 短超时）→ 504 timeout（T1 /context、T2 /instances）
 *   t03 不支持构造（SERVICE / 嵌套 NOT EXISTS）→ 502 rewrite_unavailable + 审计 deny；简单 NOT EXISTS 可改写 200
 *   t04 并发双击同一确认卡 → 唯一约束 1062：恰好一方 applied，另一方 409 card_consumed
 *   t05 留痕表直接改/删 → 触发器 SIGNAL 45000（errno 1644，AUDIT_APPEND_ONLY）；pmg_app 不可越界访问平台库
 *   t06 统一写入口 sp_event_append：pmg_app 不可越界调用，三元组缺失/非法 JSON 被拒（45000）
 *   t07 容器停（DB 不可达，备选实例指向关闭端口）→ 503（身份解析 fail-closed，日志静默不覆盖）
 * 故障矩阵逐条命中约定错误码，无裸 500；并发仅一方成功。
 */
class FaultInjectionTest {

    // ================================================================ 工具

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            return s.getLocalPort();
        }
    }

    private static Map<String, Object> instBody(String sparql) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sparql", sparql);
        m.put("operatorId", "u-owner01");
        m.put("tokenJti", "jti-owner01-a1b2c3");
        return m;
    }

    private static Map<String, Object> op(String uid) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", uid);
        m.put("tokenJti", "jti-" + uid + "-test");
        return m;
    }

    private static void waitListening(int port, int seconds) throws Exception {
        long deadline = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress("127.0.0.1", port), 300);
                return;
            } catch (IOException e) {
                Thread.sleep(200);
            }
        }
        throw new AssertionError("备选实例端口未监听: " + port);
    }

    /** 轻量 SPARQL 上游桩：fast=立即返回合法 JSON；slow=睡眠 3.5s（触发客户端超时）。 */
    static class MockSparql implements AutoCloseable {
        final HttpServer srv;
        final int port;
        private volatile boolean closed = false;

        MockSparql(boolean slow) throws IOException {
            srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            srv.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "mock-sparql");
                t.setDaemon(true);
                return t;
            }));
            srv.createContext("/sparql", ex -> {
                if (slow) {
                    try {
                        Thread.sleep(3500);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
                byte[] b = ("{\"head\":{\"vars\":[\"v\"]},\"results\":{\"bindings\":[{\"v\":"
                        + "{\"type\":\"literal\",\"value\":\"4.0.0\"}}]}}").getBytes(StandardCharsets.UTF_8);
                try {
                    ex.getResponseHeaders().set("Content-Type", "application/sparql-results+json; charset=utf-8");
                    ex.sendResponseHeaders(200, b.length);
                    try (OutputStream os = ex.getResponseBody()) {
                        os.write(b);
                    }
                } catch (IOException ignored) {
                    // 客户端已超时断开
                } finally {
                    ex.close();
                }
            });
            srv.start();
            port = srv.getAddress().getPort();
        }

        String url() {
            return "http://127.0.0.1:" + port + "/sparql";
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                srv.stop(0);
            }
        }
    }

    // ================================================================ t01 停上游 → 503

    @Test
    void t01UpstreamDownReturns503() throws Exception {
        // 1) 模拟停 Fuseki（上游桩真实停止）：T1 /context 先 200，停上游后 503；/health 降级不崩溃
        MockSparql mock = new MockSparql(false);
        Process cd = T.spawnJar("onto_context.jar", Map.of(
                "CD_PORT", "7451", "CD_DEF", mock.url(), "CD_TIMEOUT_MS", "2000"));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7451", 15), "onto_context 备选实例未启动");
            T.Res ok = T.call("http://127.0.0.1:7451", "/onto/context",
                    T.map("sparql", "SELECT ?v WHERE { ?v ?p ?o }"), 20);
            assertEquals(200, ok.status(), ok.raw());
            assertEquals(1, ok.integer("rowCount"), ok.raw());

            mock.close(); // 真实停止上游（等价停 Fuseki）

            T.Res down = T.call("http://127.0.0.1:7451", "/onto/context",
                    T.map("sparql", "SELECT ?v WHERE { ?v ?p ?o }"), 20);
            assertEquals(503, down.status(), down.raw());
            assertEquals("dependency_unavailable", down.str("code"), down.raw());
            T.Res h = T.get("http://127.0.0.1:7451", "/health");
            assertEquals(200, h.status(), h.raw());
            assertFalse(h.body().path("ok").asBoolean(true), h.raw());
            assertFalse(h.body().path("reachable").asBoolean(true), h.raw());
        } finally {
            T.stop(cd);
            mock.close();
        }

        // 2) 模拟停 Ontop（IQ_VKG 指向关闭端口）：T2 /instances → 503 + regNo 留痕
        int deadVkg = freePort();
        Process iq = T.spawnJar("onto_instances.jar", Map.of(
                "IQ_PORT", "7452", "IQ_VKG", "http://127.0.0.1:" + deadVkg + "/sparql"));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7452", 15), "onto_instances 备选实例未启动");
            T.Res r = T.call("http://127.0.0.1:7452", "/onto/instances",
                    instBody("SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }"), 30);
            assertEquals(503, r.status(), r.raw());
            assertEquals("dependency_unavailable", r.str("code"), r.raw());
            assertNotNull(r.str("regNo"), r.raw());
        } finally {
            T.stop(iq);
        }

        // 3) 模拟停 Fuseki 对 T2（IQ_DEF 指向关闭端口 → A-14 许可不可读 fail-closed）→ 503
        int deadDef = freePort();
        Process iq2 = T.spawnJar("onto_instances.jar", Map.of(
                "IQ_PORT", "7453", "IQ_DEF", "http://127.0.0.1:" + deadDef + "/sparql"));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7453", 15), "onto_instances(备选 2) 未启动");
            T.Res r = T.call("http://127.0.0.1:7453", "/onto/instances",
                    instBody("SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }"), 30);
            assertEquals(503, r.status(), r.raw());
            assertEquals("dependency_unavailable", r.str("code"), r.raw());
        } finally {
            T.stop(iq2);
        }

        // 4) 模拟停 Ontop / Fuseki 对 T3：GET /actions fail-closed 503
        int deadVkg3 = freePort();
        Process ac1 = T.spawnJar("onto_actions.jar", Map.of(
                "AC_PORT", "7454", "AC_VKG", "http://127.0.0.1:" + deadVkg3 + "/sparql"));
        try {
            waitListening(7454, 15);
            T.Res r = T.get("http://127.0.0.1:7454", "/onto/actions");
            assertEquals(503, r.status(), r.raw());
            assertEquals("dependency_unavailable", r.str("code"), r.raw());
        } finally {
            T.stop(ac1);
        }
        int deadDef3 = freePort();
        Process ac2 = T.spawnJar("onto_actions.jar", Map.of(
                "AC_PORT", "7455", "AC_DEF", "http://127.0.0.1:" + deadDef3 + "/sparql"));
        try {
            waitListening(7455, 15);
            T.Res r = T.get("http://127.0.0.1:7455", "/onto/actions");
            assertEquals(503, r.status(), r.raw());
            assertEquals("dependency_unavailable", r.str("code"), r.raw());
        } finally {
            T.stop(ac2);
        }
    }

    // ================================================================ t02 超时 → 504

    @Test
    void t02UpstreamTimeoutReturns504() throws Exception {
        MockSparql slow = new MockSparql(true);
        Process cd = T.spawnJar("onto_context.jar", Map.of(
                "CD_PORT", "7456", "CD_DEF", slow.url(), "CD_TIMEOUT_MS", "400"));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7456", 15), "onto_context(慢上游) 未启动");
            T.Res r = T.call("http://127.0.0.1:7456", "/onto/context",
                    T.map("sparql", "SELECT ?v WHERE { ?v ?p ?o }"), 20);
            assertEquals(504, r.status(), r.raw());
            assertEquals("timeout", r.str("code"), r.raw());
        } finally {
            T.stop(cd);
        }

        Process iq = T.spawnJar("onto_instances.jar", Map.of(
                "IQ_PORT", "7457", "IQ_VKG", slow.url(), "IQ_TIMEOUT_MS", "400"));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7457", 15), "onto_instances(慢上游) 未启动");
            T.Res r = T.call("http://127.0.0.1:7457", "/onto/instances",
                    instBody("SELECT ?s WHERE { ?s a <http://example.org/pmg#Project> }"), 20);
            assertEquals(504, r.status(), r.raw());
            assertEquals("timeout", r.str("code"), r.raw());
            assertNotNull(r.str("regNo"), r.raw());
        } finally {
            T.stop(iq);
            slow.close();
        }
    }

    // ================================================================ t03 不支持构造 → 502

    @Test
    void t03UnsupportedConstructReturns502() {
        // SERVICE：Ontop 不支持 → 502 rewrite_unavailable + 审计 deny
        String svcQ = "SELECT ?s WHERE { ?s ?p ?o . SERVICE <http://example.org/x> { ?s ?p ?o } }";
        T.Res r1 = T.post(T.T2, "/onto/instances", instBody(svcQ));
        assertEquals(502, r1.status(), r1.raw());
        assertEquals("rewrite_unavailable", r1.str("code"), r1.raw());
        String reg1 = r1.str("regNo");
        assertNotNull(reg1, r1.raw());

        List<Map<String, Object>> audit = T.rows(
                "SELECT JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.decision')) AS decision, "
                + "CAST(JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.httpStatus')) AS UNSIGNED) AS http_status, "
                + "JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.denyReason')) AS deny_reason "
                + "FROM t_audit_log WHERE user_id='" + T.TRACE_USER + "' AND session_id='" + T.TRACE_SESSION
                + "' AND trace_id='" + T.TRACE_ID + "' AND event_type='query.result' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.regNo'))='" + reg1 + "'");
        assertEquals(1, audit.size(), "审计 deny 行数: " + audit);
        Map<String, Object> row = audit.get(0);
        assertEquals("deny", String.valueOf(row.get("decision")));
        assertEquals("502", String.valueOf(row.get("http_status")));
        assertTrue(String.valueOf(row.get("deny_reason")).startsWith("rewrite_unavailable"),
                String.valueOf(row.get("deny_reason")));

        // 嵌套 NOT EXISTS（超出简单改写形状）→ Ontop 500 → 502 rewrite_unavailable
        String nested = "SELECT ?s WHERE { ?s <http://example.org/pmg#projectName> ?n . "
                + "FILTER NOT EXISTS { ?s <http://example.org/pmg#firstPaymentDate> ?d . "
                + "OPTIONAL { ?s <http://example.org/pmg#milestone> ?m } } }";
        T.Res r2 = T.post(T.T2, "/onto/instances", instBody(nested));
        assertEquals(502, r2.status(), r2.raw());
        assertEquals("rewrite_unavailable", r2.str("code"), r2.raw());

        // 简单 NOT EXISTS 经 QueryRewriter 改写后正常 200（不走 502）
        String simple = "SELECT ?s WHERE { ?s a <http://example.org/pmg#Project> . "
                + "FILTER NOT EXISTS { ?s <http://example.org/pmg#firstPaymentDate> ?d } }";
        T.Res r3 = T.post(T.T2, "/onto/instances", instBody(simple));
        assertEquals(200, r3.status(), r3.raw());
        assertTrue(r3.integer("rowCount") >= 0, r3.raw());
    }

    // ================================================================ t04 并发双击 → 1062

    /** 回写改造后 A-05 会真实推进业务库：用例前把项目 15 恢复为「首付未建档」（清本用例留下的首付事实）。 */
    private static void resetFirstFacts(int pid) {
        T.bsql("DELETE v FROM t_voucher v JOIN t_event e ON v.event_no=e.event_no AND v.project_id=e.project_id "
                + "WHERE e.project_id=" + pid + " AND e.event_type='evt-first'");
        T.bsql("DELETE FROM t_event WHERE project_id=" + pid + " AND event_type='evt-first'");
        T.bsql("UPDATE t_project SET first_state=NULL, first_amount=NULL, first_date=NULL WHERE id=" + pid);
    }

    @AfterAll
    static void cleanBizFacts() {
        try {
            resetFirstFacts(15);
        } catch (Exception ignored) {
        }
    }

    @Test
    void t04DoubleClickOnlyOneWins() throws Exception {
        // 回写改造后 A-05 成功会真实推进 t_project.first_state / t_event / t_voucher，用例前恢复基线以保证可重复执行
        resetFirstFacts(15);
        // t_audit_log 只追加：以随机卡号 + 本轮 trace 三元组隔离，无需清理历史
        String cid = null;
        // 本轮基线：forward_ok 的 payload 无 cardId，仅能按三元组统计，故以基线 event_id 限定"本轮"
        long baseEvent = Long.parseLong(T.scalar("SELECT COALESCE(MAX(event_id),0) FROM t_audit_log"));
        Set<String> traces = ConcurrentHashMap.newKeySet();
        try {
            T.Res init = T.call(T.T3, "/onto/actions/A-05",
                    T.map("operator", op("caiwu03"), "params", T.map(
                            "projectId", "15", "stage", "first", "amount", 3000,
                            "date", "2026-12-14", "voucherId", "INV-FI-001")), 40);
            assertEquals(200, init.status(), init.raw());
            assertEquals("need_input", init.str("status"), init.raw());
            cid = init.str("cardId");
            assertNotNull(cid, init.raw());
            if (init.str("traceId") != null) traces.add(init.str("traceId"));
            final String cidF = cid;

            CyclicBarrier barrier = new CyclicBarrier(2);
            List<T.Res> out = Collections.synchronizedList(new ArrayList<>());
            Thread[] ts = new Thread[2];
            for (int n = 0; n < 2; n++) {
                ts[n] = new Thread(() -> {
                    try {
                        barrier.await();
                    } catch (Exception ignored) {
                    }
                    out.add(T.call(T.T3, "/onto/actions/A-05/card",
                            T.map("operator", op("caiwu03"), "cardId", cidF,
                                    "fields", T.map("_confirm", true)), 40));
                });
                ts[n].start();
            }
            for (Thread t : ts) t.join();

            int applied = 0, consumed = 0, broken = 0;
            for (T.Res x : out) {
                if (x.status() == 200 && "applied".equals(x.str("status"))) applied++;
                else if (x.status() == 409 && "card_consumed".equals(x.str("code"))) consumed++;
                else broken++;
                if (x.str("traceId") != null) traces.add(x.str("traceId"));
            }
            assertEquals(1, applied, "applied 数: " + describe(out));
            assertEquals(1, consumed, "card_consumed 数: " + describe(out));
            assertEquals(0, broken, "异常结果: " + describe(out));

            // 业务幂等（payload._idem + 过程内去重）语义：同卡仅 1 条 card_consumed、仅 1 条 forward_ok
            String scope = "user_id='" + T.TRACE_USER + "' AND session_id='" + T.TRACE_SESSION
                    + "' AND trace_id='" + T.TRACE_ID + "' ";
            assertEquals("1", T.scalar("SELECT COUNT(*) FROM t_audit_log WHERE " + scope
                    + "AND event_type='action.card_consumed' "
                    + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.cardId'))='" + cid + "'"));
            String winTrace = null;
            for (T.Res x : out) if (x.status() == 200) winTrace = x.str("traceId");
            assertNotNull(winTrace);
            assertEquals("1", T.scalar("SELECT COUNT(*) FROM t_audit_log WHERE " + scope
                    + "AND event_type='action.forward_ok' AND event_id > " + baseEvent + " "
                    + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.traceId'))='" + winTrace + "'"));
            assertEquals("1", T.scalar("SELECT COUNT(*) FROM t_audit_log WHERE " + scope
                    + "AND event_type='action.card_issue' "
                    + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.cardId'))='" + cid + "'"));
        } finally {
            // t_audit_log 只追加，无清理动作
        }
    }

    private static String describe(List<T.Res> out) {
        StringBuilder sb = new StringBuilder();
        for (T.Res x : out) sb.append("[").append(x.status()).append(" ").append(x.raw()).append("] ");
        return sb.toString();
    }

    // ================================================================ t05 审计表直接改 → 45000

    @Test
    void t05AuditDirectModifyRejected45000() throws Exception {
        String up = T.sqlError("UPDATE t_audit_log SET payload_json='{}' WHERE event_id > 0 LIMIT 1");
        assertNotNull(up, "t_audit_log UPDATE 应被触发器拒绝");
        assertTrue(up.contains("1644"), up);
        assertTrue(up.contains("AUDIT_APPEND_ONLY"), up);
        assertTrue(up.contains("forbids UPDATE"), up);

        String del = T.sqlError("DELETE FROM t_audit_log WHERE event_id > 0 LIMIT 1");
        assertNotNull(del, "t_audit_log DELETE 应被触发器拒绝");
        assertTrue(del.contains("1644"), del);
        assertTrue(del.contains("AUDIT_APPEND_ONLY"), del);
        assertTrue(del.contains("forbids DELETE"), del);

        // 业务库账号（pmg_app）无平台库授权：不可越界读平台留痕表 → 1044/1142 拒绝
        SQLException ex1 = assertThrows(SQLException.class, () -> {
            try (Connection c = T.connAs("pmg_app", "PMG_APP_PASSWORD");
                 Statement st = c.createStatement()) {
                st.executeQuery("SELECT COUNT(*) FROM t_audit_log");
            }
        });
        assertTrue(ex1.getErrorCode() == 1142 || ex1.getErrorCode() == 1044,
                "pmg_app 不应可读留痕表（1044/1142 拒绝）: " + ex1.getErrorCode() + " " + ex1.getMessage());

        // 平台库级访问权账号：过程 sp_event_append 在库内，可 SELECT 留痕
        try (Connection c = T.connAs("onto_app", "ONTO_APP_PASSWORD");
             Statement st = c.createStatement()) {
            st.executeQuery("SELECT COUNT(*) FROM t_audit_log").close();
        }

        // SQL 1644 → 409 audit_rejected 映射
        assertEquals(ErrorCode.AUDIT_REJECTED, ErrorCode.fromSqlError(1644));
        assertEquals(409, ErrorCode.AUDIT_REJECTED.httpStatus());
        assertEquals("audit_rejected", ErrorCode.AUDIT_REJECTED.code());
    }

    // ================================================================ t06 锚点不授应用账号

    @Test
    void t06AuditAnchorNotGrantedToApps() throws Exception {
        // 业务库账号（pmg_app）无平台库授权：不可越界调用平台库过程 sp_event_append（1044/1142/1370）
        SQLException ex = assertThrows(SQLException.class, () -> {
            try (Connection c = T.connAs("pmg_app", "PMG_APP_PASSWORD");
                 Statement st = c.createStatement()) {
                st.execute("CALL sp_event_append('u','s','t','query.result','{}',NULL)");
            }
        });
        assertTrue(ex.getErrorCode() == 1142 || ex.getErrorCode() == 1044 || ex.getErrorCode() == 1370
                        || ex.getMessage().toLowerCase().contains("denied"),
                ex.getErrorCode() + " " + ex.getMessage());

        // 过程内强制宿主三要素非空：缺失即 SIGNAL 45000（契约 fail-closed）
        String err = T.sqlError("CALL sp_event_append('', 's', 't', 'query.result', '{}', NULL)");
        assertNotNull(err, "缺少 user_id 应被过程拒绝");
        assertTrue(err.contains("TRACE_CONTEXT_REQUIRED") || err.contains("45000"), err);

        // payload 非法 JSON 被过程拒绝（MySQL 5.7 CHECK 不执行的补偿）
        String err2 = T.sqlError("CALL sp_event_append('u', 's', 't', 'query.result', 'not-json', NULL)");
        assertNotNull(err2, "非法 payload 应被过程拒绝");
        assertTrue(err2.contains("CHECK_FAILED") || err2.contains("45000"), err2);
    }

    // ================================================================ t07 容器停（DB 不可达）→ 503

    @Test
    void t07ContainerDownReturns503() throws Exception {
        int deadDb = freePort();
        // T2 /instances：身份解析连接治理库失败 → 503 dependency_unavailable + regNo
        Process iq = T.spawnJar("onto_instances.jar", Map.of(
                "IQ_PORT", "7458", "DB_PORT", String.valueOf(deadDb)));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7458", 15), "onto_instances(DB 不可达) 未启动");
            T.Res r = T.call("http://127.0.0.1:7458", "/onto/instances",
                    instBody("SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }"), 40);
            assertEquals(503, r.status(), r.raw());
            assertEquals("dependency_unavailable", r.str("code"), r.raw());
            assertNotNull(r.str("regNo"), r.raw());
        } finally {
            T.stop(iq);
        }

        // T3 首发：身份 503；身份失败留痕写不进时不得覆盖为 500（logQuiet）
        Process ac = T.spawnJar("onto_actions.jar", Map.of(
                "AC_PORT", "7459", "DB_PORT", String.valueOf(deadDb)));
        try {
            waitListening(7459, 15);
            T.Res r = T.call("http://127.0.0.1:7459", "/onto/actions/A-05",
                    T.map("operator", op("caiwu03"), "params", T.map(
                            "projectId", "15", "stage", "first", "amount", 100,
                            "date", "2026-12-14", "voucherId", "INV-FI-DB")), 40);
            assertEquals(503, r.status(), r.raw());
            assertEquals("dependency_unavailable", r.str("code"), r.raw());
        } finally {
            T.stop(ac);
        }
    }
}
