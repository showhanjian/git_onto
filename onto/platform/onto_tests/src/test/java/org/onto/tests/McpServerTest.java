package org.onto.tests;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T4-1f onto_mcp 15 项 JUnit 迁移：stdio 驱动真实 onto_mcp.jar，连真实 7301/7302/7303。
 * 覆盖原型 graphdb/test_mcp_unified.py U1–U14 与 L5 H5 宿主协同观测点：
 * 协议握手/工具清单/资源模板/stdio 纯净、onto_context 只读、onto_instances 授权与留痕、
 * onto_actions 出卡、onto_card_view 视图/列表、onto_card_submit 回执、onto_card_cancel 幂等视图、
 * 协议错误分类（-32601 未知方法 / -32602 参数与未知工具 / -32002 未知资源）、越权保留 code、stdout 仅 JSON-RPC 帧。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class McpServerTest {
    private static final String SESSION = "mcp-test-" + java.util.UUID.randomUUID().toString().replace("-", "");
    private static final ObjectMapper M = new ObjectMapper();
    private static Mcp mcp;
    private static JsonNode golden;
    private static String P1, P2, cid, cid2;

    // ---------------------------------------------------------------- stdio 客户端

    static class ToolRes {
        JsonNode rpc, result, body;
        String text;
        boolean isError;

        String errCode() {
            return (rpc.path("error").path("code")).isMissingNode() ? null : rpc.path("error").path("code").asText();
        }
    }

    static class Mcp {
        final Process p;
        final BufferedWriter w;
        final BlockingQueue<JsonNode> q = new LinkedBlockingQueue<>();
        final List<String> raw = Collections.synchronizedList(new ArrayList<>());
        int n = 0;

        Mcp() throws Exception {
            Path jar = T.repoRoot().resolve("onto").resolve("app").resolve("onto_mcp.jar");
            assertTrue(java.nio.file.Files.isRegularFile(jar), "onto_mcp.jar missing: " + jar);
            ProcessBuilder pb = new ProcessBuilder("java",
                    "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                    "-Dsun.stdout.encoding=UTF-8", "-Dsun.stderr.encoding=UTF-8",
                    "-Duser.timezone=Asia/Shanghai", "-Xmx384m",
                    "-jar", jar.toString());
            pb.directory(T.repoRoot().toFile());
            p = pb.start();
            w = new BufferedWriter(new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8));
            Thread rd = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        String t = line.trim();
                        if (t.isEmpty()) continue;
                        raw.add(t);
                        try {
                            q.add(M.readTree(t));
                        } catch (Exception e) {
                            q.add(M.createObjectNode().put("__bad__", t));
                        }
                    }
                } catch (Exception ignored) {
                }
            }, "mcp-stdout-reader");
            rd.setDaemon(true);
            rd.start();
            Thread err = new Thread(() -> {
                try (InputStream in = p.getErrorStream()) {
                    byte[] buf = new byte[4096];
                    while (in.read(buf) != -1) {
                        // 丢弃 stderr（日志不污染协议流）
                    }
                } catch (Exception ignored) {
                }
            }, "mcp-stderr-drain");
            err.setDaemon(true);
            err.start();
        }

        synchronized JsonNode request(String method, Object params) {
            n++;
            int mid = n;
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("jsonrpc", "2.0");
            msg.put("id", mid);
            msg.put("method", method);
            if (params != null) msg.put("params", params);
            try {
                w.write(M.writeValueAsString(msg) + "\n");
                w.flush();
                long deadline = System.currentTimeMillis() + 40000L;
                while (System.currentTimeMillis() < deadline) {
                    JsonNode r = q.poll(Math.max(0, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                    if (r == null) break;
                    if (r.path("id").asInt(-1) == mid) return r;
                }
            } catch (Exception e) {
                return M.createObjectNode().set("error",
                        M.createObjectNode().put("code", -1).put("message", String.valueOf(e)));
            }
            return M.createObjectNode().set("error",
                    M.createObjectNode().put("code", -1).put("message", "timeout"));
        }

        void notify(String method) {
            try {
                Map<String, Object> msg = new LinkedHashMap<>();
                msg.put("jsonrpc", "2.0");
                msg.put("method", method);
                w.write(M.writeValueAsString(msg) + "\n");
                w.flush();
            } catch (Exception ignored) {
            }
        }

        JsonNode callTool(String name, Map<String, Object> arguments) {
            Map<String, Object> args = new java.util.LinkedHashMap<>(arguments);
            args.put("userId", T.TRACE_USER);
            args.put("sessionId", SESSION);
            args.put("traceId", T.TRACE_ID);
            return request("tools/call", Map.of("name", name, "arguments", args));
        }

        ToolRes tool(String name, Map<String, Object> arguments) {
            ToolRes tr = new ToolRes();
            tr.rpc = callTool(name, arguments);
            tr.result = tr.rpc.path("result");
            tr.isError = tr.result.path("isError").asBoolean(false);
            tr.text = tr.result.path("content").path(0).path("text").asText("");
            tr.body = parseBody(tr.text);
            return tr;
        }

        void close() {
            try {
                w.close();
            } catch (Exception ignored) {
            }
            try {
                p.destroy();
                if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly();
            } catch (Exception e) {
                p.destroyForcibly();
            }
        }
    }

    /** 从工具文本中提取 JSON 主体（文本前可能有中文提示行）。 */
    static JsonNode parseBody(String text) {
        if (text == null) return M.createObjectNode();
        int i = text.indexOf('{');
        int j = text.lastIndexOf('}');
        if (i < 0 || j <= i) return M.createObjectNode();
        try {
            return M.readTree(text.substring(i, j + 1));
        } catch (Exception e) {
            return M.createObjectNode();
        }
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private static String freshProject() {
        // 跨库查询（业务表 pmg.t_project + 留痕表 onto.t_audit_log）：走平台库连接，业务表加库名前缀
        return T.scalar("SELECT p.id FROM pmg.t_project p WHERE p.sign_state='state-sign-signed' "
                + "AND p.first_state IS NULL AND p.milestone IS NOT NULL "
                + "AND NOT EXISTS (SELECT 1 FROM t_audit_log f WHERE f.user_id='" + T.TRACE_USER + "' "
                + "AND f.session_id='" + SESSION + "' AND f.trace_id='" + T.TRACE_ID + "' "
                + "AND f.event_type='external.receipt' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(f.payload_json,'$.domain'))='first' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(f.payload_json,'$.projectId'))=CAST(p.id AS CHAR)) "
                + "ORDER BY p.id LIMIT 1");
    }

    @BeforeAll
    static void setUp() throws Exception {
        // t_audit_log 只追加：以独立会话隔离
        Path gp = Path.of("tests", "baseline", "svc-mcp-handshake.json");
        if (!java.nio.file.Files.exists(gp)) {
            gp = Path.of("..", "..", "tests", "baseline", "svc-mcp-handshake.json");
        }
        golden = M.readTree(java.nio.file.Files.readAllBytes(gp)).path("result");
        mcp = new Mcp();
    }

    @AfterAll
    static void tearDown() {
        // 回写改造后 t10 的 A-05 会把 P1 推进为「首付未收款」：清理本轮用例在 P1 上产生的首付事实，
        // 恢复为「首付未建档」，保证用例可重复执行（t_audit_log 只追加，不清理）。
        if (P1 != null) {
            try {
                T.bsql("DELETE v FROM t_voucher v JOIN t_event e ON v.event_no=e.event_no AND v.project_id=e.project_id "
                        + "WHERE e.project_id=" + P1 + " AND e.event_type='evt-first'");
                T.bsql("DELETE FROM t_event WHERE project_id=" + P1 + " AND event_type='evt-first'");
                T.bsql("UPDATE t_project SET first_state=NULL, first_amount=NULL, first_date=NULL WHERE id=" + P1);
            } catch (Exception ignored) {
            }
        }
        if (mcp != null) mcp.close();

    }

    // ---------------------------------------------------------------- 15 项

    @Test
    @Order(1)
    void t01InitializeHandshake() {
        JsonNode r = mcp.request("initialize", map("protocolVersion", "2024-11-05", "capabilities", map(),
                "clientInfo", map("name", "junit-mcp", "version", "0")));
        JsonNode res = r.path("result");
        assertEquals(golden.path("initialize"), res, "initialize 须与金标准 svc-mcp-handshake 逐字段一致");
        assertEquals("onto_tools", res.path("serverInfo").path("name").asText());
        assertEquals("2.0.0", res.path("serverInfo").path("version").asText());
        assertEquals("2024-11-05", res.path("protocolVersion").asText());
        assertEquals("2025-03-26", mcp.request("initialize", map("protocolVersion", "2025-03-26"))
                .path("result").path("protocolVersion").asText());
        mcp.notify("notifications/initialized");
    }

    @Test
    @Order(2)
    void t02ToolsListSixTools() {
        JsonNode r = mcp.request("tools/list", null);
        JsonNode tools = r.path("result").path("tools");
        List<String> names = new ArrayList<>();
        for (JsonNode t : tools) names.add(t.path("name").asText());
        assertEquals(List.of("onto_context", "onto_instances", "onto_actions",
                "onto_card_view", "onto_card_submit", "onto_card_cancel"), names);
        assertEquals(golden.path("tools"), tools, "6 工具定义须与金标准一致");
    }

    @Test
    @Order(3)
    void t03ResourcesListAndRead() {
        JsonNode r = mcp.request("resources/list", null);
        JsonNode resources = r.path("result").path("resources");
        assertEquals(golden.path("resources"), resources, "2 资源模板须与金标准一致");
        java.util.Set<String> uris = new java.util.HashSet<>();
        for (JsonNode x : resources) uris.add(x.path("uri").asText());
        assertEquals(java.util.Set.of("onto://queries/actions", "onto://queries/action-fields"), uris);

        JsonNode read = mcp.request("resources/read", map("uri", "onto://queries/actions"));
        String text = read.path("result").path("contents").path(0).path("text").asText("");
        assertTrue(text.contains("SELECT") && text.contains("?actionId"), text.substring(0, Math.min(120, text.length())));
        assertEquals("application/sparql-query", read.path("result").path("contents").path(0).path("mimeType").asText());
        String expected = T.readRepo("onto/conf/queries/actions.rq");
        assertEquals(expected.trim(), text.trim().replace("\r\n", "\n").trim(), "模板原文应与 onto/conf/queries/actions.rq 一致");
        JsonNode bad = mcp.request("resources/read", map("uri", "onto://queries/nope"));
        // MCP 规范（SDK 0.18.x）：未知资源 -> -32002 Resource not found
        assertEquals(-32002, bad.path("error").path("code").asInt(), bad.toString());
    }

    @Test
    @Order(4)
    void t04OntoContextSelect() {
        String q = "PREFIX pm: <http://example.org/pmg#>\nSELECT ?a WHERE { ?a a pm:Action }";
        ToolRes tr = mcp.tool("onto_context", map("sparql", q));
        assertFalse(tr.isError, tr.text);
        assertEquals(14, tr.body.path("rowCount").asInt(-1), tr.text.substring(0, Math.min(200, tr.text.length())));
        assertTrue(tr.text.contains("定义库"), "应带行数提示");
    }

    @Test
    @Order(5)
    void t05OntoContextWriteRejected() {
        ToolRes tr = mcp.tool("onto_context", map("sparql", "INSERT DATA { <urn:x> <urn:p> 1 }"));
        assertTrue(tr.isError, tr.text);
        assertEquals("query_not_select", tr.body.path("code").asText(), tr.text);
        assertTrue(tr.text.contains("code"), tr.text.substring(0, Math.min(160, tr.text.length())));
    }

    @Test
    @Order(6)
    void t06OntoInstancesAuthorized() {
        String q = "PREFIX pm: <http://example.org/pmg#>\nSELECT (COUNT(*) AS ?c) WHERE { ?s a pm:Project }";
        ToolRes tr = mcp.tool("onto_instances", map("sparql", q, "operatorId", "fzr01", "tokenJti", "jti-fzr01-test"));
        assertFalse(tr.isError, tr.text);
        String regNo = tr.body.path("regNo").asText("");
        assertFalse(regNo.isEmpty(), "应返回登记号: " + tr.text);
        String expect = T.bscalar("SELECT COUNT(*) FROM t_project");
        assertEquals(expect, tr.body.path("rows").path(0).path("c").asText(),
                "role-A 查询行数应与 t_project 一致: " + tr.text);
    }

    @Test
    @Order(7)
    void t07OntoInstancesForbidden() {
        String q = "PREFIX pm: <http://example.org/pmg#>\nSELECT (COUNT(*) AS ?c) WHERE { ?s a pm:Project }";
        ToolRes tr = mcp.tool("onto_instances", map("sparql", q, "operatorId", "u-system01", "tokenJti", "jti-system01-test"));
        assertTrue(tr.isError, tr.text);
        assertEquals("no_permission", tr.body.path("code").asText(), tr.text);
        assertFalse(tr.body.path("regNo").asText("").isEmpty(), "被拒也应保留登记号: " + tr.text);
    }

    @Test
    @Order(8)
    void t08OntoActIssuesCard() {
        P1 = freshProject();
        assertNotNull(P1, "需存在已签约未首付项目");
        ToolRes tr = mcp.tool("onto_actions", map("actionId", "A-05", "operatorId", "hostmcp",
                "tokenJti", "jti-hostmcp-test", "params", map("projectId", P1, "stage", "first")));
        assertFalse(tr.isError, tr.text);
        assertEquals("need_input", tr.body.path("status").asText(), tr.text);
        cid = tr.body.path("cardId").asText("");
        assertFalse(cid.isEmpty(), tr.text);
        assertEquals("首付登记", tr.body.path("title").asText());
        assertEquals(2, tr.body.path("missing").size(), "缺失项应列出 amount/date（登记无 voucherId）: " + tr.text);
    }

    @Test
    @Order(9)
    void t09OntoCardsViewAndConditionalErrors() {
        ToolRes tr = mcp.tool("onto_card_view", map("op", "view", "cardId", cid));
        assertFalse(tr.isError, tr.text);
        assertEquals("open", tr.body.path("state").asText(), tr.text);
        assertEquals(cid, tr.body.path("cardId").asText());
        assertEquals("need_input", tr.body.path("status").asText());
        // 条件必填与非法 op 均为协议错误 -32602
        JsonNode noCard = mcp.callTool("onto_card_view", map("op", "view"));
        assertEquals(-32602, noCard.path("error").path("code").asInt(-1), noCard.toString());
        JsonNode noOp = mcp.callTool("onto_card_view", map("op", "list"));
        assertEquals(-32602, noOp.path("error").path("code").asInt(-1), noOp.toString());
        JsonNode badOp = mcp.callTool("onto_card_view", map("op", "bad"));
        assertEquals(-32602, badOp.path("error").path("code").asInt(-1), badOp.toString());
    }

    @Test
    @Order(10)
    void t10OntoCardSubmitApplied() {
        ToolRes tr = mcp.tool("onto_card_submit", map("actionId", "A-05", "cardId", cid,
                "operatorId", "hostmcp", "tokenJti", "jti-hostmcp-test",
                "fields", map("amount", 1000, "date", LocalDate.now().toString())));
        assertFalse(tr.isError, tr.text);
        assertEquals("applied", tr.body.path("status").asText(), tr.text);
        String onto = tr.body.path("receipt").path("authoritative").path("ontoState").asText("");
        assertEquals("state-first-unpaid", onto, tr.text);
        assertFalse(tr.body.path("receipt").path("echo").path("idempotencyKey").asText("").isEmpty());
        assertFalse(tr.body.path("traceId").asText("").isEmpty());
    }

    @Test
    @Order(11)
    void t11OntoCardsListExcludesConsumed() {
        ToolRes tr = mcp.tool("onto_card_view", map("op", "list", "operatorId", "hostmcp"));
        assertFalse(tr.isError, tr.text);
        JsonNode cards = tr.body.path("cards");
        assertTrue(cards.isArray(), tr.text.substring(0, Math.min(200, tr.text.length())));
        List<String> ids = new ArrayList<>();
        for (JsonNode c : cards) ids.add(c.path("cardId").asText());
        assertFalse(ids.contains(cid), "已消费卡不应出现在开放卡列表: " + ids);
        assertEquals(cards.size(), tr.body.path("count").asInt(-1));
    }

    @Test
    @Order(12)
    void t12OntoActCardAndCancel() {
        P2 = freshProject();
        assertNotNull(P2, "需存在第二张已签约未首付项目");
        ToolRes act = mcp.tool("onto_actions", map("actionId", "A-05", "operatorId", "hostmcp",
                "tokenJti", "jti-hostmcp-test", "params", map("projectId", P2, "stage", "first")));
        assertFalse(act.isError, act.text);
        cid2 = act.body.path("cardId").asText("");
        assertFalse(cid2.isEmpty(), act.text);
        ToolRes cancel = mcp.tool("onto_card_cancel", map("actionId", "A-05", "cardId", cid2,
                "operatorId", "hostmcp", "tokenJti", "jti-hostmcp-test", "reason", "MCP JUnit 测试"));
        assertFalse(cancel.isError, cancel.text);
        assertEquals("cancelled", cancel.body.path("status").asText(""), cancel.text);
        ToolRes view = mcp.tool("onto_card_view", map("op", "view", "cardId", cid2));
        assertFalse(view.isError, view.text);
        assertEquals("cancelled", view.body.path("state").asText(), view.text);
        assertEquals("closed", view.body.path("status").asText(), view.text);
    }

    @Test
    @Order(13)
    void t13UnknownToolAndMethod() {
        JsonNode r = mcp.callTool("onto_no_such_tool", map());
        // MCP 规范（SDK 0.18.x）：未知工具 -> -32602 Invalid params，data 标明工具名
        assertEquals(-32602, r.path("error").path("code").asInt(-1), r.toString());
        assertTrue(r.path("error").toString().contains("onto_no_such_tool"), r.toString());
        JsonNode r2 = mcp.request("no/such/method", null);
        assertEquals(-32601, r2.path("error").path("code").asInt(-1), r2.toString());
        JsonNode ping = mcp.request("ping", null);
        assertTrue(ping.path("result").isObject() && ping.path("result").size() == 0, ping.toString());
    }

    @Test
    @Order(14)
    void t14MissingArgumentsProtocolError() {
        JsonNode r = mcp.callTool("onto_instances", map("sparql", "SELECT ?s WHERE { ?s ?p ?o }"));
        assertEquals(-32602, r.path("error").path("code").asInt(-1), r.toString());
        String msg = r.path("error").path("message").asText("");
        assertTrue(msg.contains("operatorId") && msg.contains("tokenJti"), "应点名缺失参数: " + msg);
        JsonNode r2 = mcp.callTool("onto_actions", map("actionId", "A-01"));
        assertEquals(-32602, r2.path("error").path("code").asInt(-1), r2.toString());
        assertTrue(r2.path("error").path("message").asText("").contains("operatorId"), r2.toString());
    }

    @Test
    @Order(15)
    void t15OverreachKeepsCodeAndStdoutPurity() {
        ToolRes tr = mcp.tool("onto_actions", map("actionId", "A-02", "operatorId", "hostmcp2",
                "tokenJti", "jti-hostmcp2-test",
                "params", map("requestId", "q", "projectId", "6", "stage", "sign", "changes", "amount=1")));
        assertTrue(tr.isError, "越权调用应经 MCP 返回 isError: " + tr.text);
        assertEquals("prohibition", tr.body.path("code").asText(), tr.text);
        assertTrue(tr.text.contains("prohibition"), "文本应保留服务端 code: " + tr.text);

        List<String> raw = new ArrayList<>(mcp.raw);
        assertFalse(raw.isEmpty(), "应捕获 stdout 帧");
        List<String> bad = new ArrayList<>();
        for (String line : raw) {
            if (!line.startsWith("{")) {
                bad.add(line);
                continue;
            }
            try {
                M.readTree(line);
            } catch (Exception e) {
                bad.add(line);
            }
        }
        assertTrue(bad.isEmpty(), "stdout 只应含 JSON-RPC 帧，异常行: " + bad);
    }
}
