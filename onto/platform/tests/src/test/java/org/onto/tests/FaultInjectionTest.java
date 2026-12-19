package org.onto.tests;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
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
 *   t05 审计表直接改 → 触发器 SIGNAL 45000（errno 1644，AUDIT_APPEND_ONLY）；应用账号无直写权
 *   t06 sp_audit_anchor 不授任何应用账号（SHOW GRANTS + 调用拒绝 1370）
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
        Process cd = T.spawnJar("context-discover.jar", Map.of(
                "CD_PORT", "7451", "CD_DEF", mock.url(), "CD_TIMEOUT_MS", "2000"));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7451", 15), "context-discover 备选实例未启动");
            T.Res ok = T.call("http://127.0.0.1:7451", "/context",
                    T.map("sparql", "SELECT ?v WHERE { ?v ?p ?o }"), 20);
            assertEquals(200, ok.status(), ok.raw());
            assertEquals(1, ok.integer("rowCount"), ok.raw());

            mock.close(); // 真实停止上游（等价停 Fuseki）

            T.Res down = T.call("http://127.0.0.1:7451", "/context",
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
        Process iq = T.spawnJar("instances-query.jar", Map.of(
                "IQ_PORT", "7452", "IQ_VKG", "http://127.0.0.1:" + deadVkg + "/sparql"));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7452", 15), "instances-query 备选实例未启动");
            T.Res r = T.call("http://127.0.0.1:7452", "/instances",
                    instBody("SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }"), 30);
            assertEquals(503, r.status(), r.raw());
            assertEquals("dependency_unavailable", r.str("code"), r.raw());
            assertNotNull(r.str("regNo"), r.raw());
        } finally {
            T.stop(iq);
        }

        // 3) 模拟停 Fuseki 对 T2（IQ_DEF 指向关闭端口 → A-14 许可不可读 fail-closed）→ 503
        int deadDef = freePort();
        Process iq2 = T.spawnJar("instances-query.jar", Map.of(
                "IQ_PORT", "7453", "IQ_DEF", "http://127.0.0.1:" + deadDef + "/sparql"));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7453", 15), "instances-query(备选 2) 未启动");
            T.Res r = T.call("http://127.0.0.1:7453", "/instances",
                    instBody("SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }"), 30);
            assertEquals(503, r.status(), r.raw());
            assertEquals("dependency_unavailable", r.str("code"), r.raw());
        } finally {
            T.stop(iq2);
        }

        // 4) 模拟停 Ontop / Fuseki 对 T3：GET /actions fail-closed 503
        int deadVkg3 = freePort();
        Process ac1 = T.spawnJar("action-control.jar", Map.of(
                "AC_PORT", "7454", "AC_VKG", "http://127.0.0.1:" + deadVkg3 + "/sparql"));
        try {
            waitListening(7454, 15);
            T.Res r = T.get("http://127.0.0.1:7454", "/pmg/kinetic/v1/actions");
            assertEquals(503, r.status(), r.raw());
            assertEquals("dependency_unavailable", r.str("code"), r.raw());
        } finally {
            T.stop(ac1);
        }
        int deadDef3 = freePort();
        Process ac2 = T.spawnJar("action-control.jar", Map.of(
                "AC_PORT", "7455", "AC_DEF", "http://127.0.0.1:" + deadDef3 + "/sparql"));
        try {
            waitListening(7455, 15);
            T.Res r = T.get("http://127.0.0.1:7455", "/pmg/kinetic/v1/actions");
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
        Process cd = T.spawnJar("context-discover.jar", Map.of(
                "CD_PORT", "7456", "CD_DEF", slow.url(), "CD_TIMEOUT_MS", "400"));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7456", 15), "context-discover(慢上游) 未启动");
            T.Res r = T.call("http://127.0.0.1:7456", "/context",
                    T.map("sparql", "SELECT ?v WHERE { ?v ?p ?o }"), 20);
            assertEquals(504, r.status(), r.raw());
            assertEquals("timeout", r.str("code"), r.raw());
        } finally {
            T.stop(cd);
        }

        Process iq = T.spawnJar("instances-query.jar", Map.of(
                "IQ_PORT", "7457", "IQ_VKG", slow.url(), "IQ_TIMEOUT_MS", "400"));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7457", 15), "instances-query(慢上游) 未启动");
            T.Res r = T.call("http://127.0.0.1:7457", "/instances",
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
        T.Res r1 = T.post(T.T2, "/instances", instBody(svcQ));
        assertEquals(502, r1.status(), r1.raw());
        assertEquals("rewrite_unavailable", r1.str("code"), r1.raw());
        String reg1 = r1.str("regNo");
        assertNotNull(reg1, r1.raw());

        List<Map<String, Object>> audit = T.rows(
                "SELECT decision, http_status, deny_reason FROM onto.t_query_log WHERE request_id='" + reg1 + "'");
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
        T.Res r2 = T.post(T.T2, "/instances", instBody(nested));
        assertEquals(502, r2.status(), r2.raw());
        assertEquals("rewrite_unavailable", r2.str("code"), r2.raw());

        // 简单 NOT EXISTS 经 QueryRewriter 改写后正常 200（不走 502）
        String simple = "SELECT ?s WHERE { ?s a <http://example.org/pmg#Project> . "
                + "FILTER NOT EXISTS { ?s <http://example.org/pmg#firstPaymentDate> ?d } }";
        T.Res r3 = T.post(T.T2, "/instances", instBody(simple));
        assertEquals(200, r3.status(), r3.raw());
        assertTrue(r3.integer("rowCount") >= 0, r3.raw());
    }

    // ================================================================ t04 并发双击 → 1062

    @Test
    void t04DoubleClickOnlyOneWins() throws Exception {
        T.sql("DELETE FROM onto.t_ext_fact WHERE domain='first' AND project_id=15");
        String cid = null;
        Set<String> traces = ConcurrentHashMap.newKeySet();
        try {
            T.Res init = T.call(T.T3, "/pmg/kinetic/v1/actions/A-05",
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
                    out.add(T.call(T.T3, "/pmg/kinetic/v1/actions/A-05/card",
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

            // 唯一约束 1062 落库语义：同卡仅 1 条 card_consumed、仅 1 条 forward_ok（按胜方 trace）
            assertEquals("1", T.scalar("SELECT COUNT(*) FROM onto.t_action_log WHERE card_id='" + cid
                    + "' AND event_type='card_consumed'"));
            // 胜方 trace 必为 applied 的 traceId
            String winTrace = null;
            for (T.Res x : out) if (x.status() == 200) winTrace = x.str("traceId");
            assertNotNull(winTrace);
            assertEquals("1", T.scalar("SELECT COUNT(*) FROM onto.t_action_log WHERE trace_id='"
                    + winTrace + "' AND event_type='forward_ok'"));
            assertEquals("1", T.scalar("SELECT COUNT(*) FROM onto.t_action_log WHERE card_id='" + cid
                    + "' AND event_type='card_issue'"));
        } finally {
            try {
                if (cid != null) T.sql("DELETE FROM onto.t_action_log WHERE card_id='" + cid + "'");
                for (String t : traces) T.sql("DELETE FROM onto.t_action_log WHERE trace_id='" + t + "'");
                T.sql("DELETE FROM onto.t_ext_fact WHERE domain='first' AND project_id=15");
            } catch (Exception ignored) {
            }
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
        String up = T.sqlError("UPDATE onto.t_query_log SET decision='allow' WHERE seq > 0 LIMIT 1");
        assertNotNull(up, "t_query_log UPDATE 应被触发器拒绝");
        assertTrue(up.contains("1644"), up);
        assertTrue(up.contains("AUDIT_APPEND_ONLY"), up);
        assertTrue(up.contains("forbids UPDATE"), up);

        String del = T.sqlError("DELETE FROM onto.t_query_log WHERE seq > 0 LIMIT 1");
        assertNotNull(del, "t_query_log DELETE 应被触发器拒绝");
        assertTrue(del.contains("1644"), del);
        assertTrue(del.contains("AUDIT_APPEND_ONLY"), del);
        assertTrue(del.contains("forbids DELETE"), del);

        // 应用账号无直写权（onto_audit_app 仅 SELECT + EXECUTE sp_audit_append）
        SQLException ex1 = assertThrows(SQLException.class, () -> {
            try (Connection c = T.connAs("onto_audit_app", "ONTO_AUDIT_APP_PASSWORD");
                 Statement st = c.createStatement()) {
                st.executeUpdate("UPDATE onto.t_query_log SET decision='allow' WHERE seq > 0 LIMIT 1");
            }
        });
        assertTrue(ex1.getErrorCode() == 1142 || ex1.getMessage().toLowerCase().contains("denied"),
                "onto_audit_app UPDATE 应被拒: " + ex1.getErrorCode() + " " + ex1.getMessage());

        SQLException ex2 = assertThrows(SQLException.class, () -> {
            try (Connection c = T.connAs("onto_app", "ONTO_APP_PASSWORD");
                 Statement st = c.createStatement()) {
                st.executeUpdate("INSERT INTO onto.t_query_log (event_type,request_id,user_id,role,"
                        + "created_at,prev_hash,row_hash) VALUES ('result','X','u','r',NOW(),'x','y')");
            }
        });
        assertTrue(ex2.getErrorCode() == 1142 || ex2.getMessage().toLowerCase().contains("denied"),
                "onto_app INSERT 应被拒: " + ex2.getErrorCode() + " " + ex2.getMessage());

        // SQL 1644 → 409 audit_rejected 映射
        assertEquals(ErrorCode.AUDIT_REJECTED, ErrorCode.fromSqlError(1644));
        assertEquals(409, ErrorCode.AUDIT_REJECTED.httpStatus());
        assertEquals("audit_rejected", ErrorCode.AUDIT_REJECTED.code());
    }

    // ================================================================ t06 锚点不授应用账号

    @Test
    void t06AuditAnchorNotGrantedToApps() throws Exception {
        String[] users = {"onto_app", "onto_gov_app", "onto_audit_app"};
        for (String u : users) {
            List<Map<String, Object>> grants = T.rows("SHOW GRANTS FOR '" + u + "'@'%'");
            StringBuilder all = new StringBuilder();
            for (Map<String, Object> g : grants) {
                for (Object v : g.values()) all.append(String.valueOf(v)).append("\n");
            }
            String text = all.toString();
            assertFalse(text.contains("sp_audit_anchor"), u + " 不应被授予 sp_audit_anchor:\n" + text);
            if ("onto_audit_app".equals(u)) {
                assertTrue(text.contains("sp_audit_append"), "onto_audit_app 应可 EXECUTE sp_audit_append:\n" + text);
            }
        }

        // 应用账号调用锚点过程被拒（errno 1370 execute command denied）
        SQLException ex = assertThrows(SQLException.class, () -> {
            try (Connection c = T.connAs("onto_audit_app", "ONTO_AUDIT_APP_PASSWORD");
                 Statement st = c.createStatement()) {
                st.execute("CALL onto.sp_audit_anchor()");
            }
        });
        assertEquals(1370, ex.getErrorCode(), ex.getMessage());
        assertTrue(ex.getMessage().toLowerCase().contains("denied"), ex.getMessage());

        SQLException ex2 = assertThrows(SQLException.class, () -> {
            try (Connection c = T.connAs("onto_app", "ONTO_APP_PASSWORD");
                 Statement st = c.createStatement()) {
                st.execute("CALL onto.sp_audit_anchor()");
            }
        });
        assertTrue(ex2.getErrorCode() == 1370 || ex2.getMessage().toLowerCase().contains("denied"),
                ex2.getErrorCode() + " " + ex2.getMessage());
    }

    // ================================================================ t07 容器停（DB 不可达）→ 503

    @Test
    void t07ContainerDownReturns503() throws Exception {
        int deadDb = freePort();
        // T2 /instances：身份解析连接治理库失败 → 503 dependency_unavailable + regNo
        Process iq = T.spawnJar("instances-query.jar", Map.of(
                "IQ_PORT", "7458", "DB_PORT", String.valueOf(deadDb)));
        try {
            assertTrue(T.waitUp("http://127.0.0.1:7458", 15), "instances-query(DB 不可达) 未启动");
            T.Res r = T.call("http://127.0.0.1:7458", "/instances",
                    instBody("SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }"), 40);
            assertEquals(503, r.status(), r.raw());
            assertEquals("dependency_unavailable", r.str("code"), r.raw());
            assertNotNull(r.str("regNo"), r.raw());
        } finally {
            T.stop(iq);
        }

        // T3 首发：身份 503；身份失败留痕写不进时不得覆盖为 500（logQuiet）
        Process ac = T.spawnJar("action-control.jar", Map.of(
                "AC_PORT", "7459", "DB_PORT", String.valueOf(deadDb)));
        try {
            waitListening(7459, 15);
            T.Res r = T.call("http://127.0.0.1:7459", "/pmg/kinetic/v1/actions/A-05",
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
