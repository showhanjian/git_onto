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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T4-4 E2E 与 MCP 宿主联调（商机建档 → 签约 → 首付 → 验收 → 尾款 全链）：
 * 宿主以 `java -Dfile.encoding=UTF-8 -jar onto/app/onto_mcp.jar` 启动并走 stdio JSON-RPC，
 * 全部业务调用只经 MCP 6 工具（onto_context/onto_instances/onto_actions/onto_card_view/onto_card_submit/onto_card_cancel）
 * 与 2 资源（onto://queries/actions、onto://queries/action-field）完成；真实连 7301/7302/7303/7311(/{domain})/3030/MariaDB（T2 内嵌 VKG，取消 8080）。
 *
 * 说明：外部回执与动作/查询留痕统一落 t_audit_log（external.receipt / action.* / query.result）；业务事实由外部四服务成功后回写业务库 pmg（t_project/t_event/t_voucher），平台不写业务事实。
 * E2E 在阶段间以 root 更新本用例自建项目（固定 project_code=E2E-CHAIN-001）的状态列并渐进挂凭证，
 * 模拟权威业务库随阶段推进的数据变化，从而让 G3 形状判据（sign-unsigned / voucher-* / first-unpaid ...）
 * 在真实 Ontop 虚拟图上被实际求值而非 SKIP 降级；用例结束按 project_id 级联清理全部自有数据。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class E2eTest {
    private static final ObjectMapper M = new ObjectMapper();
    private static final String CODE = "E2E-CHAIN-001";
    private static final String NAME = "全链联调测试项目（商机→签约→首付→验收→尾款）";
    private static final String U_FZR = "fzr01";     // role-A
    private static final String J_FZR = "jti-fzr01-test";
    private static final String U_CW = "caiwu01";    // role-C
    private static final String J_CW = "jti-caiwu01-test";
    private static final String P_PROJ = "http://example.org/pmg#project/";
    /** 本轮运行独占会话（t_audit_log 只追加，按三元组隔离历史运行）。 */
    private static final String SESSION = "e2e-" + java.util.UUID.randomUUID().toString().replace("-", "");
    private static final String TRACE = T.TRACE_ID;
    private static final String AMT_SIGN = "120000";
    private static final String DATE_SIGN = "2026-12-14";
    private static final String AMT_FIRST = "36000";
    private static final String DATE_FIRST = "2026-12-15";
    private static final String AMT_ACCEPT = "108000";
    private static final String DATE_ACCEPT = "2026-12-16";
    private static final String AMT_FINAL = "12000";
    private static final String DATE_FINAL = "2026-12-17";

    private static Host host;
    private static JsonNode golden;
    private static String pid;

    // ================================================================ 宿主（stdio MCP 客户端）

    static class ToolRes {
        JsonNode rpc, result, body;
        String text;
        boolean isError;

        String status() {
            return body.path("status").asText("");
        }

        String code() {
            return body.path("code").asText("");
        }

        String receiptOnto() {
            return body.path("receipt").path("authoritative").path("ontoState").asText("");
        }

        String receiptState() {
            return body.path("receipt").path("authoritative").path("state").asText("");
        }
    }

    /** 模拟 MCP 宿主：进程 + 换行分隔 JSON-RPC 2.0 / UTF-8 字节流。 */
    static class Host {
        final Process p;
        final BufferedWriter w;
        final BlockingQueue<JsonNode> q = new LinkedBlockingQueue<>();
        final List<String> raw = Collections.synchronizedList(new ArrayList<>());
        int n = 0;

        Host() throws Exception {
            Path jar = T.repoRoot().resolve("onto").resolve("app").resolve("onto_mcp.jar");
            assertTrue(Files.isRegularFile(jar), "onto_mcp.jar missing: " + jar);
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
            }, "e2e-mcp-stdout");
            rd.setDaemon(true);
            rd.start();
            Thread err = new Thread(() -> {
                try (InputStream in = p.getErrorStream()) {
                    byte[] buf = new byte[4096];
                    while (in.read(buf) != -1) {
                        // 日志走 stderr，不污染协议流
                    }
                } catch (Exception ignored) {
                }
            }, "e2e-mcp-stderr");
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
                long deadline = System.currentTimeMillis() + 60000L;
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
            Map<String, Object> args = new LinkedHashMap<>(arguments);
            args.put("userId", T.TRACE_USER);
            args.put("sessionId", SESSION);
            args.put("traceId", TRACE);
            return request("tools/call", T.map("name", name, "arguments", args));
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

    // ================================================================ 工具

    private static ToolRes act(String action, String user, String jti, Map<String, Object> params) {
        return host.tool("onto_actions", T.map("actionId", action, "operatorId", user, "tokenJti", jti, "params", params));
    }

    private static ToolRes submit(String action, String cardId, String user, String jti,
                                  Map<String, Object> fields) {
        return host.tool("onto_card_submit", T.map("actionId", action, "cardId", cardId,
                "operatorId", user, "tokenJti", jti, "fields", fields));
    }

    private static ToolRes cancel(String action, String cardId, String user, String jti, String reason) {
        return host.tool("onto_card_cancel", T.map("actionId", action, "cardId", cardId,
                "operatorId", user, "tokenJti", jti, "reason", reason));
    }

    private static ToolRes view(String cardId) {
        return host.tool("onto_card_view", T.map("op", "view", "cardId", cardId));
    }

    private static ToolRes list(String operatorId) {
        return host.tool("onto_card_view", T.map("op", "list", "operatorId", operatorId));
    }

    /** 断言一次「出确认卡」：need_input + confirm 模式 + cardId 非空。 */
    private static String expectConfirmCard(ToolRes tr, String title) {
        assertFalse(tr.isError, "出卡不应报错: " + tr.text);
        assertEquals("need_input", tr.status(), "应进入人工确认: " + tr.text);
        assertEquals("confirm", tr.body.path("mode").asText(), tr.text);
        assertEquals(title, tr.body.path("title").asText(), tr.text);
        assertEquals("open", tr.body.path("state").asText(), tr.text);
        String cid = tr.body.path("cardId").asText("");
        assertFalse(cid.isEmpty(), "缺少 cardId: " + tr.text);
        return cid;
    }

    /** 断言提交后 applied，并核对回执权威态 / 幂等键 / 被评估形状（非 SKIP）。 */
    private static void assertApplied(ToolRes tr, String action, String domain, String state, String ontoState,
                                      String idemKey) {
        assertFalse(tr.isError, action + " 应通过: " + tr.text);
        assertEquals("applied", tr.status(), action + " 应 applied: " + tr.text);
        JsonNode auth = tr.body.path("receipt").path("authoritative");
        assertEquals(domain, auth.path("domain").asText(), tr.text);
        assertEquals(state, auth.path("state").asText(), tr.text);
        assertEquals(ontoState, auth.path("ontoState").asText(), tr.text);
        assertEquals(pid, auth.path("projectId").asText(), tr.text);
        assertEquals(idemKey, tr.body.path("receipt").path("echo").path("idempotencyKey").asText(), tr.text);
        assertFalse(tr.body.path("receipt").path("echo").path("replayed").asBoolean(true), tr.text);
        List<String> skipped = new ArrayList<>();
        for (JsonNode s : tr.body.path("skipped")) skipped.add(s.asText());
        assertTrue(skipped.isEmpty(), action + " 前置形状应全部实际求值（非 SKIP 降级）: " + skipped);
        assertFalse(tr.body.path("traceId").asText("").isEmpty(), "缺少 traceId");
    }


    private static String q(String sql) {
        String v = T.scalar(sql);
        return v == null ? "" : v;
    }

    /** 业务库 pmg 查询（t_project/t_event/t_voucher 已归属业务库）。 */
    private static String bq(String sql) {
        String v = T.bscalar(sql);
        return v == null ? "" : v;
    }

    /** DECIMAL(14,2) 读回带两位小数（如 120000.00），金额断言统一去尾零后比较。 */
    private static String money(String v) {
        if (v != null && v.endsWith(".00")) return v.substring(0, v.length() - 3);
        return v == null ? "" : v;
    }

    /** 仅统计本轮会话三元组下的留痕事件（t_audit_log 只追加，按三元组隔离）。 */
    private static String auditCount(String where) {
        return q("SELECT COUNT(*) FROM t_audit_log WHERE user_id='" + T.TRACE_USER
                + "' AND session_id='" + SESSION + "' AND trace_id='" + TRACE + "' AND " + where);
    }

    private static String auditWhere(String where) {
        return "SELECT COUNT(*) FROM t_audit_log WHERE user_id='" + T.TRACE_USER
                + "' AND session_id='" + SESSION + "' AND trace_id='" + TRACE + "' AND " + where;
    }

    /** 清理本用例自有数据（按固定 project_code 级联；同时清理重复编号拒绝留痕）。 */
    private static void cleanup() {
        // t_audit_log 只追加（禁 UPDATE/DELETE），历史运行以独立 session 三元组隔离，不在此清理；
        // 业务事实表的自建项目仍按固定 project_code 级联清理。
        try {
            List<Map<String, Object>> rows = T.brows(
                    "SELECT id FROM t_project WHERE project_code='" + CODE + "'");
            for (Map<String, Object> r : rows) {
                String id = String.valueOf(r.get("id"));
                T.bsql("DELETE FROM t_voucher WHERE project_id=" + id);
                T.bsql("DELETE FROM t_event WHERE project_id=" + id);
                T.bsql("DELETE FROM t_project WHERE id=" + id);
            }
        } catch (Exception ignored) {
        }
    }

    private static String json(Object o) {
        try {
            return M.writeValueAsString(o);
        } catch (Exception e) {
            return "";
        }
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    @BeforeAll
    static void setUp() throws Exception {
        cleanup();
        golden = M.readTree(Files.readAllBytes(
                T.repoRoot().resolve("onto/tests/baseline/svc-mcp-handshake.json"))).path("result");
        host = new Host();
    }

    @AfterAll
    static void tearDown() {
        try {
            cleanup();
        } finally {
            if (host != null) host.close();
        }
    }

    // ================================================================ 用例

    @Test
    @Order(1)
    void t01HostProbeHandshakeAndEndpointFingerprint() {
        // 1) initialize 与金标准逐字段一致
        JsonNode init = host.request("initialize", T.map("protocolVersion", "2024-11-05",
                "capabilities", T.map(), "clientInfo", T.map("name", "e2e-host-probe", "version", "1.0")));
        assertEquals(golden.path("initialize"), init.path("result"), "initialize 须与金标准一致");
        host.notify("notifications/initialized");

        // 2) 6 工具 2 资源：清单与金标准逐字段一致
        JsonNode toolsRes = host.request("tools/list", null).path("result");
        assertEquals(golden.path("tools"), toolsRes.path("tools"), "6 工具定义须与金标准一致");
        List<String> names = new ArrayList<>();
        for (JsonNode t : toolsRes.path("tools")) names.add(t.path("name").asText());
        assertEquals(List.of("onto_context", "onto_instances", "onto_actions",
                "onto_card_view", "onto_card_submit", "onto_card_cancel"), names);
        JsonNode resRes = host.request("resources/list", null).path("result");
        assertEquals(golden.path("resources"), resRes.path("resources"), "2 资源模板须与金标准一致");
        List<String> uris = new ArrayList<>();
        for (JsonNode r : resRes.path("resources")) uris.add(r.path("uri").asText());
        // MCP SDK 资源列表按 uri 升序返回
        assertEquals(List.of("onto://queries/action-fields", "onto://queries/actions"), uris);

        // 3) 2 资源可读且与 conf/queries 原文一致
        JsonNode actions = host.request("resources/read", T.map("uri", "onto://queries/actions")).path("result");
        assertEquals("application/sparql-query", actions.path("contents").path(0).path("mimeType").asText());
        assertEquals(T.readRepo("onto/conf/queries/actions.rq").trim(),
                actions.path("contents").path(0).path("text").asText("").replace("\r\n", "\n").trim(),
                "动作模板原文须与 conf/queries/actions.rq 一致");
        JsonNode af = host.request("resources/read", T.map("uri", "onto://queries/action-fields")).path("result");
        assertEquals("application/sparql-query", af.path("contents").path(0).path("mimeType").asText());
        assertEquals(T.readRepo("onto/conf/queries/action-fields.rq").trim(),
                af.path("contents").path(0).path("text").asText("").replace("\r\n", "\n").trim(),
                "字段模板原文须与 conf/queries/action-fields.rq 一致");

        // 4) ping + stdout 仅 JSON-RPC 帧
        JsonNode pong = host.request("ping", null);
        assertTrue(pong.path("result").isObject() && pong.path("result").size() == 0, pong.toString());
        List<String> bad = new ArrayList<>();
        for (String line : new ArrayList<>(host.raw)) {
            if (!line.startsWith("{")) bad.add(line);
            else {
                try {
                    M.readTree(line);
                } catch (Exception e) {
                    bad.add(line);
                }
            }
        }
        assertTrue(bad.isEmpty(), "stdout 仅应含 JSON-RPC 帧: " + bad);

        // 5) 端点指纹：各服务 /health + 图库与数据库 + 握手摘要
        JsonNode h1 = T.get(T.T1, "/health").body();
        JsonNode h2 = T.get(T.T2, "/health").body();
        JsonNode h3 = T.get(T.T3, "/health").body();
        assertTrue(h1.path("ok").asBoolean(), h1.toString());
        assertEquals("onto_context", h1.path("service").asText());
        assertTrue(h1.path("reachable").asBoolean(), h1.toString());
        assertTrue(h2.path("ok").asBoolean(), h2.toString());
        assertEquals("onto_instances", h2.path("service").asText());
        assertEquals(13, h3.path("actions").asInt(-1), h3.toString());
        Map<String, Object> ext = new LinkedHashMap<>();
        JsonNode extHealth = T.get(T.EXT_BASE, "/health").body();
        assertTrue(extHealth.path("ok").asBoolean(), extHealth.toString());
        assertEquals(4, extHealth.path("domains").size(), extHealth.toString());
        String[][] extDefs = {{"contract", T.EXT_CONTRACT, "contract"}, {"first", T.EXT_FIRST, "fund"},
                {"acceptance", T.EXT_ACCEPTANCE, "acceptance"}, {"final", T.EXT_FINAL, "fund"}};
        for (String[] d : extDefs) {
            JsonNode eh = T.get(d[1], "/health").body();
            assertTrue(eh.path("ok").asBoolean(), eh.toString());
            assertEquals(d[0], eh.path("domain").asText(), eh.toString());
            assertEquals(d[2], eh.path("system").asText(), eh.toString());
            ext.put(d[0], eh);
        }
        JsonNode defCount = sparqlCount(T.FUSEKI, "/onto_def/sparql",
                "SELECT (COUNT(*) AS ?c) WHERE { ?s ?p ?o }");
        assertEquals("1440", defCount.asText(), "Fuseki onto_def 三元组数（重载后基线：凭证改为完成时挂载、去掉 4 个凭证前置形状）");
        JsonNode vkgProjects = sparqlCount(T.ONTOP, "/sparql",
                "PREFIX pm: <http://example.org/pmg#> SELECT (COUNT(*) AS ?c) WHERE { ?s a pm:Project }");
        assertEquals(bq("SELECT COUNT(*) FROM t_project"), vkgProjects.asText(),
                "Ontop 虚拟图项目数应与业务库 t_project 一致");
        String dbVersion = q("SELECT VERSION()");

        Map<String, Object> fp = new LinkedHashMap<>();
        fp.put("capturedAt", java.time.OffsetDateTime.now().withNano(0).toString());
        fp.put("host", T.map("command", "java -Dfile.encoding=UTF-8 -jar onto/app/onto_mcp.jar",
                "transport", "stdio", "protocolVersion", "2024-11-05",
                "tools", names.size(), "resources", uris.size(),
                "initializeSha256", sha256(json(init.path("result"))),
                "toolsSha256", sha256(json(toolsRes.path("tools"))),
                "resourcesSha256", sha256(json(resRes.path("resources"))),
                "golden", "svc-mcp-handshake.json 逐字段一致"));
        fp.put("endpoints", T.map(
                "onto_context", T.map("base", T.T1, "health", h1),
                "onto_instances", T.map("base", T.T2, "health", h2),
                "onto_actions", T.map("base", T.T3, "health", h3),
                "onto_connectors", ext,
                "fuseki", T.map("base", T.FUSEKI, "dataset", "onto_def", "triples", defCount.asText()),
                "ontop", T.map("base", T.ONTOP, "endpoint", "/sparql", "projects", vkgProjects.asText()),
                "mariadb", T.map("container", "pmg-mysql", "db", "onto", "version", dbVersion)));
        try {
            System.out.println("E2E_FINGERPRINT " + M.writeValueAsString(fp));
        } catch (Exception ignored) {
        }
    }

    private static JsonNode sparqlCount(String base, String path, String sparql) {
        String u;
        try {
            u = path + "?query=" + URLEncoder.encode(sparql, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        T.Res r = T.get(base, u);
        assertTrue(r.status() == 200 && r.body().path("results").isObject(),
                "SPARQL 探测失败 " + base + path + " -> " + r.status() + " " + r.raw());
        return r.body().path("results").path("bindings").path(0).path("c").path("value");
    }

    @Test
    @Order(2)
    void t02McpContextAndInstancesToolsUsable() {
        // onto_context：定义库 14 动作
        ToolRes ctx = host.tool("onto_context", T.map("sparql",
                "PREFIX pm: <http://example.org/pmg#>\nSELECT ?a WHERE { ?a a pm:Action }"));
        assertFalse(ctx.isError, ctx.text);
        assertEquals(14, ctx.body.path("rowCount").asInt(-1), ctx.text);

        // onto_instances：A-14 许可角色查项目数；响应带 regNo 且审计 result/allow 落库
        ToolRes iq = host.tool("onto_instances", T.map("sparql",
                "PREFIX pm: <http://example.org/pmg#>\nSELECT (COUNT(*) AS ?c) WHERE { ?s a pm:Project }",
                "operatorId", U_FZR, "tokenJti", J_FZR));
        assertFalse(iq.isError, iq.text);
        String regNo = iq.body.path("regNo").asText("");
        assertFalse(regNo.isEmpty(), iq.text);
        assertEquals(bq("SELECT COUNT(*) FROM t_project"),
                iq.body.path("rows").path(0).path("c").asText(), "实例库项目数应与 t_project 一致");
        String auditRows = auditCount("event_type='query.result' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.regNo'))='" + regNo + "' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.decision'))='allow' "
                + "AND CAST(JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.httpStatus')) AS UNSIGNED)=200");
        assertEquals("1", auditRows, "审计应付费记录 result/allow: " + regNo);
    }

    @Test
    @Order(3)
    void t03SignRegisterCreatesProjectFromOpportunity() {
        // A-01 签约登记（商机阶段：项目尚不存在 → 受理建档并分配内部序号 → 确认卡 → 回填 → 转发 draft）
        ToolRes call1 = act("A-01", U_FZR, J_FZR, T.map("projectName", NAME, "stage", "sign",
                "projectCode", CODE, "amount", AMT_SIGN, "date", DATE_SIGN));
        String cid = expectConfirmCard(call1, "签约登记");
        pid = call1.body.path("project").asText("");
        assertTrue(pid.matches("^\\d+$"), "建档应分配内部序号: " + call1.text);
        assertEquals("1", bq("SELECT COUNT(*) FROM t_project WHERE project_code='" + CODE + "'"),
                "签约登记应建档 t_project");

        // 卡片视图 + 列表（onto_card_view）
        ToolRes v = view(cid);
        assertFalse(v.isError, v.text);
        assertEquals("open", v.body.path("state").asText(), v.text);
        assertEquals("need_input", v.body.path("status").asText(), v.text);
        ToolRes ls = list(U_FZR);
        assertFalse(ls.isError, ls.text);
        assertTrue(cardIds(ls).contains(cid), "我的开放卡列表应含新卡: " + ls.text);

        // 回填确认（_confirm=true）
        ToolRes sub = submit("A-01", cid, U_FZR, J_FZR, T.map("_confirm", true));
        // 幂等键：{projectId} 缺省取路径 project（A-01 参数族不含 projectId），得到 "{projectId}:sign"
        assertApplied(sub, "A-01", "contract", "draft", "state-sign-unsigned", pid + ":sign");
        // 业务事实回写：状态/里程碑 + 事件 1 条（evt-sign/act-register）+ 金额日期；登记不挂凭证（凭证在完成时挂）
        assertEquals("state-sign-unsigned", bq("SELECT IFNULL(sign_state,'') FROM t_project WHERE id=" + pid),
                "A-01 回写：签约状态应为未签约");
        assertEquals("ms-sign", bq("SELECT IFNULL(milestone,'') FROM t_project WHERE id=" + pid),
                "A-01 回写：里程碑应为签约");
        assertEquals("1", bq("SELECT COUNT(*) FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-sign' AND action_type='act-register'"), "A-01 应回写 1 条签约登记事件");
        assertEquals("0", bq("SELECT COUNT(*) FROM t_voucher WHERE project_id=" + pid),
                "A-01 登记不挂凭证（凭证在完成动作 A-04 挂接）");
        assertEquals(AMT_SIGN, money(bq("SELECT IFNULL(sign_amount,'') FROM t_project WHERE id=" + pid)), "A-01 应回写签约金额");
        assertEquals(DATE_SIGN, bq("SELECT IFNULL(sign_date,'') FROM t_project WHERE id=" + pid), "A-01 应回写签约日期");
        assertEquals("1", auditCount("event_type='external.receipt' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.domain'))='contract' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.projectId'))='" + pid + "' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.state'))='draft' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ontoState'))='state-sign-unsigned' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ver'))='1'"),
                "应落外部回执 draft/state-sign-unsigned");
        assertEquals("1", auditCount("event_type='action.card_issue' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.cardId'))='" + cid + "'"), "应留痕 card_issue");
        assertEquals("1", auditCount("event_type='action.card_consumed' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.cardId'))='" + cid + "'"), "应留痕 card_consumed");
        ToolRes consumed = view(cid);
        assertEquals("consumed", consumed.body.path("state").asText(), consumed.text);
        assertEquals("closed", consumed.body.path("status").asText(), consumed.text);

        // A-01 重码：同 projectCode 重复建档 → 400 project_code_duplicate（不出卡、不新增行）
        ToolRes dup = act("A-01", U_FZR, J_FZR, T.map("projectName", "重复编号测试项目", "stage", "sign",
                "projectCode", CODE, "amount", "1", "date", DATE_SIGN));
        assertTrue(dup.isError, "重码应被拒: " + dup.text);
        assertEquals("project_code_duplicate", dup.code(), dup.text);
        assertEquals("project", dup.body.path("stage").asText(), dup.text);
        assertEquals("1", bq("SELECT COUNT(*) FROM t_project WHERE project_code='" + CODE + "'"),
                "重码不得新增项目");
    }

    private static List<String> cardIds(ToolRes ls) {
        List<String> ids = new ArrayList<>();
        for (JsonNode c : ls.body.path("cards")) ids.add(c.path("cardId").asText());
        return ids;
    }

    @Test
    @Order(4)
    void t04SignCompleteAdvancesToSigned() {
        assertNotNull(pid, "前置 A-01 未建档");
        ToolRes call = act("A-04", U_FZR, J_FZR, T.map("projectId", pid, "stage", "sign",
                "amount", AMT_SIGN, "date", DATE_SIGN, "voucherId", "HT-E2E-001", "projectCode", CODE));
        String cid = expectConfirmCard(call, "签约完成");
        ToolRes sub = submit("A-04", cid, U_FZR, J_FZR, T.map("_confirm", true));
        assertApplied(sub, "A-04", "contract", "effective", "state-sign-signed", pid + ":sign:complete");
        assertEquals("1", auditCount("event_type='external.receipt' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.domain'))='contract' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.projectId'))='" + pid + "' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.state'))='effective' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ontoState'))='state-sign-signed' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ver'))='2'"),
                "合同域应推进 effective/state-sign-signed（ver=2）");

        // 业务事实回写（A-04）：状态/里程碑由外部服务写回；不代建首付组
        assertEquals("state-sign-signed", bq("SELECT IFNULL(sign_state,'') FROM t_project WHERE id=" + pid), "A-04 应回写已签约");
        assertEquals("ms-first", bq("SELECT IFNULL(milestone,'') FROM t_project WHERE id=" + pid), "A-04 应推进里程碑为首付");
        assertEquals("", bq("SELECT IFNULL(first_state,'') FROM t_project WHERE id=" + pid), "A-04 不代建首付组");
        assertEquals("2", bq("SELECT COUNT(*) FROM t_event WHERE project_id=" + pid), "A-01 + A-04 应共 2 条事件");
        assertEquals("1", bq("SELECT COUNT(*) FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-sign' AND action_type='act-complete'"), "A-04 应回写签约完成事件");
        // 完成挂证：凭证号取完成入参 voucherId，挂在本条完成事件上
        assertEquals("1", bq("SELECT COUNT(*) FROM t_voucher WHERE project_id=" + pid
                + " AND voucher_no='HT-E2E-001' AND voucher_type='vtype-contract' AND belongs_stage='stage-sign'"),
                "A-04 完成时应挂 1 份合同凭证（凭证号=入参 voucherId）");
        assertEquals(bq("SELECT event_no FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-sign' AND action_type='act-complete'"),
                bq("SELECT event_no FROM t_voucher WHERE project_id=" + pid + " AND voucher_no='HT-E2E-001'"),
                "合同凭证应挂在签约完成事件上");
    }

    @Test
    @Order(5)
    void t05FirstPaymentRegisterCancelAndComplete() {
        assertNotNull(pid, "前置 A-01 未建档");
        // 首付登记（A-05 role-C）：先出确认卡 → 取消（onto_card_cancel）→ 重开卡 → 提交
        Map<String, Object> p5 = T.map("projectId", pid, "stage", "first",
                "amount", AMT_FIRST, "date", DATE_FIRST);
        ToolRes call1 = act("A-05", U_CW, J_CW, p5);
        String c1 = expectConfirmCard(call1, "首付登记");
        ToolRes c = cancel("A-05", c1, U_CW, J_CW, "E2E 取消重开");
        assertFalse(c.isError, c.text);
        assertEquals("cancelled", c.body.path("status").asText(), c.text);
        assertEquals("cancelled", c.body.path("state").asText(), c.text);
        assertFalse(c.body.path("replayed").asBoolean(true), c.text);
        ToolRes v1 = view(c1);
        assertEquals("cancelled", v1.body.path("state").asText(), v1.text);
        assertEquals("closed", v1.body.path("status").asText(), v1.text);
        assertEquals("0", auditCount("event_type='action.card_consumed' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.cardId'))='" + c1 + "'"), "取消卡不得被消费");

        ToolRes call2 = act("A-05", U_CW, J_CW, p5);
        String c2 = expectConfirmCard(call2, "首付登记");
        assertNotEquals(c1, c2, "重开应为新卡");
        ToolRes sub5 = submit("A-05", c2, U_CW, J_CW, T.map("_confirm", true));
        assertApplied(sub5, "A-05", "first", "expecting", "state-first-unpaid", pid + ":first");

        // 业务事实回写（A-05）：首付组建档（不挂凭证，凭证在 A-07 完成时挂）
        assertEquals("state-first-unpaid", bq("SELECT IFNULL(first_state,'') FROM t_project WHERE id=" + pid), "A-05 应回写首付未收款");
        assertEquals(AMT_FIRST, money(bq("SELECT IFNULL(first_amount,'') FROM t_project WHERE id=" + pid)), "A-05 应回写首付金额");
        assertEquals(DATE_FIRST, bq("SELECT IFNULL(first_date,'') FROM t_project WHERE id=" + pid), "A-05 应回写首付日期");
        assertEquals("0", bq("SELECT COUNT(*) FROM t_voucher WHERE project_id=" + pid
                + " AND voucher_type='vtype-first-invoice'"), "A-05 登记不挂凭证（凭证在 A-07 完成时挂）");
        assertEquals("1", bq("SELECT COUNT(*) FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-first' AND action_type='act-register'"), "A-05 应回写首付登记事件");

        // A-07 首付完成（role-C；回执需 bankRef）
        ToolRes call7 = act("A-07", U_CW, J_CW, T.map("projectId", pid, "stage", "first",
                "amount", AMT_FIRST, "date", DATE_FIRST, "voucherId", "FP-E2E-001", "bankRef", "BANK-E2E-001"));
        String c7 = expectConfirmCard(call7, "首付完成");
        ToolRes sub7 = submit("A-07", c7, U_CW, J_CW, T.map("_confirm", true));
        assertApplied(sub7, "A-07", "first", "received", "state-first-paid", pid + ":first:complete");
        assertEquals("1", auditCount("event_type='external.receipt' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.domain'))='first' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.projectId'))='" + pid + "' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.state'))='received' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ontoState'))='state-first-paid' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ver'))='2' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.bankRef'))='BANK-E2E-001'"),
                "首付域应推进 received/state-first-paid");

        assertEquals("state-first-paid", bq("SELECT IFNULL(first_state,'') FROM t_project WHERE id=" + pid), "A-07 应回写首付已收款");
        assertEquals("1", bq("SELECT COUNT(*) FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-first' AND action_type='act-complete'"), "A-07 应回写首付完成事件");
        assertEquals("1", bq("SELECT COUNT(*) FROM t_voucher WHERE project_id=" + pid
                + " AND voucher_no='FP-E2E-001' AND voucher_type='vtype-first-invoice' AND belongs_stage='stage-first'"),
                "A-07 完成时应挂 1 份首付发票（凭证号=入参 voucherId）");
        assertEquals(bq("SELECT event_no FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-first' AND action_type='act-complete'"),
                bq("SELECT event_no FROM t_voucher WHERE project_id=" + pid + " AND voucher_no='FP-E2E-001'"),
                "首付发票应挂在首付完成事件上");
    }

    @Test
    @Order(6)
    void t06AcceptanceRegisterAndComplete() {
        assertNotNull(pid, "前置 A-01 未建档");
        ToolRes call8 = act("A-08", U_FZR, J_FZR, T.map("projectId", pid, "stage", "accept",
                "amount", AMT_ACCEPT, "date", DATE_ACCEPT));
        String c8 = expectConfirmCard(call8, "验收登记");
        ToolRes sub8 = submit("A-08", c8, U_FZR, J_FZR, T.map("_confirm", true));
        assertApplied(sub8, "A-08", "acceptance", "pending", "state-accept-pending", pid + ":accept");

        assertEquals("state-accept-pending", bq("SELECT IFNULL(accept_state,'') FROM t_project WHERE id=" + pid), "A-08 应回写验收未验收");
        assertEquals("ms-accept", bq("SELECT IFNULL(milestone,'') FROM t_project WHERE id=" + pid), "A-08 应推进里程碑为验收");
        assertEquals(AMT_ACCEPT, money(bq("SELECT IFNULL(accept_amount,'') FROM t_project WHERE id=" + pid)), "A-08 应回写验收金额");
        assertEquals("0", bq("SELECT COUNT(*) FROM t_voucher WHERE project_id=" + pid
                + " AND voucher_type='vtype-acceptance'"), "A-08 登记不挂凭证（凭证在 A-10 完成时挂）");

        ToolRes call10 = act("A-10", U_FZR, J_FZR, T.map("projectId", pid, "stage", "accept",
                "amount", AMT_ACCEPT, "date", DATE_ACCEPT, "voucherId", "YS-E2E-001"));
        String c10 = expectConfirmCard(call10, "验收完成");
        ToolRes sub10 = submit("A-10", c10, U_FZR, J_FZR, T.map("_confirm", true));
        assertApplied(sub10, "A-10", "acceptance", "passed", "state-accept-passed", pid + ":accept:complete");
        assertEquals("1", auditCount("event_type='external.receipt' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.domain'))='acceptance' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.projectId'))='" + pid + "' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.state'))='passed' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ontoState'))='state-accept-passed' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ver'))='2'"),
                "验收域应推进 passed/state-accept-passed");

        // 验收完成回写：验收态已验收 + 里程碑推进到尾款（本体 T7、T3）；不代建尾款组
        assertEquals("state-accept-passed", bq("SELECT IFNULL(accept_state,'') FROM t_project WHERE id=" + pid), "A-10 应回写已验收");
        assertEquals("ms-final", bq("SELECT IFNULL(milestone,'') FROM t_project WHERE id=" + pid), "A-10 应推进里程碑为尾款");
        assertEquals("", bq("SELECT IFNULL(final_state,'') FROM t_project WHERE id=" + pid), "A-10 不代建尾款组");
        assertEquals("1", bq("SELECT COUNT(*) FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-accept' AND action_type='act-complete'"), "A-10 应回写验收完成事件");
        assertEquals("1", bq("SELECT COUNT(*) FROM t_voucher WHERE project_id=" + pid
                + " AND voucher_no='YS-E2E-001' AND voucher_type='vtype-acceptance' AND belongs_stage='stage-accept'"),
                "A-10 完成时应挂 1 份验收报告（凭证号=入参 voucherId）");
        assertEquals(bq("SELECT event_no FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-accept' AND action_type='act-complete'"),
                bq("SELECT event_no FROM t_voucher WHERE project_id=" + pid + " AND voucher_no='YS-E2E-001'"),
                "验收报告应挂在验收完成事件上");
    }

    @Test
    @Order(7)
    void t07FinalPaymentRegisterAndComplete() {
        assertNotNull(pid, "前置 A-01 未建档");
        ToolRes call11 = act("A-11", U_CW, J_CW, T.map("projectId", pid, "stage", "final",
                "amount", AMT_FINAL, "date", DATE_FINAL));
        String c11 = expectConfirmCard(call11, "尾款登记");
        ToolRes sub11 = submit("A-11", c11, U_CW, J_CW, T.map("_confirm", true));
        assertApplied(sub11, "A-11", "final", "expecting", "state-final-unpaid", pid + ":final");

        assertEquals("state-final-unpaid", bq("SELECT IFNULL(final_state,'') FROM t_project WHERE id=" + pid), "A-11 应回写尾款未收款");
        assertEquals(AMT_FINAL, money(bq("SELECT IFNULL(final_amount,'') FROM t_project WHERE id=" + pid)), "A-11 应回写尾款金额");
        assertEquals(DATE_FINAL, bq("SELECT IFNULL(final_date,'') FROM t_project WHERE id=" + pid), "A-11 应回写尾款日期");
        assertEquals("0", bq("SELECT COUNT(*) FROM t_voucher WHERE project_id=" + pid
                + " AND voucher_type='vtype-final-invoice'"), "A-11 登记不挂凭证（凭证在 A-13 完成时挂）");
        assertEquals("1", bq("SELECT COUNT(*) FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-final' AND action_type='act-register'"), "A-11 应回写尾款登记事件");

        ToolRes call13 = act("A-13", U_CW, J_CW, T.map("projectId", pid, "stage", "final",
                "amount", AMT_FINAL, "date", DATE_FINAL, "voucherId", "WP-E2E-001", "bankRef", "BANK-E2E-002"));
        String c13 = expectConfirmCard(call13, "尾款完成");
        ToolRes sub13 = submit("A-13", c13, U_CW, J_CW, T.map("_confirm", true));
        assertApplied(sub13, "A-13", "final", "received", "state-final-paid", pid + ":final:complete");
        assertEquals("1", auditCount("event_type='external.receipt' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.domain'))='final' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.projectId'))='" + pid + "' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.state'))='received' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ontoState'))='state-final-paid' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ver'))='2' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.bankRef'))='BANK-E2E-002'"),
                "尾款域应推进 received/state-final-paid");

        assertEquals("state-final-paid", bq("SELECT IFNULL(final_state,'') FROM t_project WHERE id=" + pid), "A-13 应回写尾款已收款");
        assertEquals("1", bq("SELECT COUNT(*) FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-final' AND action_type='act-complete'"), "A-13 应回写尾款完成事件");
        assertEquals("1", bq("SELECT COUNT(*) FROM t_voucher WHERE project_id=" + pid
                + " AND voucher_no='WP-E2E-001' AND voucher_type='vtype-final-invoice' AND belongs_stage='stage-final'"),
                "A-13 完成时应挂 1 份尾款发票（凭证号=入参 voucherId）");
        assertEquals(bq("SELECT event_no FROM t_event WHERE project_id=" + pid
                + " AND event_type='evt-final' AND action_type='act-complete'"),
                bq("SELECT event_no FROM t_voucher WHERE project_id=" + pid + " AND voucher_no='WP-E2E-001'"),
                "尾款发票应挂在尾款完成事件上");
    }

    @Test
    @Order(8)
    void t08FullChainClosureAndAudit() {
        assertNotNull(pid, "前置 A-01 未建档");
        // 1) 业务库终态（四阶段 + 里程碑）
        Map<String, Object> p = T.brows("SELECT sign_state,first_state,accept_state,final_state,milestone "
                + "FROM t_project WHERE id=" + pid).get(0);
        assertEquals("state-sign-signed", p.get("sign_state"));
        assertEquals("state-first-paid", p.get("first_state"));
        assertEquals("state-accept-passed", p.get("accept_state"));
        assertEquals("state-final-paid", p.get("final_state"));
        assertEquals("ms-final", p.get("milestone"));

        // 1b) 业务事实回写：事件 8 条（A-01/04/05/07/08/10/11/13 各 1 条）、凭证 4 份
        assertEquals("8", bq("SELECT COUNT(*) FROM t_event WHERE project_id=" + pid), "全链应有 8 条业务事件");
        assertEquals("4", bq("SELECT COUNT(*) FROM t_voucher WHERE project_id=" + pid), "全链应有 4 份凭证");

        // 2) 外部四域回执终态（t_audit_log external.receipt）
        assertEquals("contract|effective|state-sign-signed|2", fact("contract"), "合同域终态");
        assertEquals("first|received|state-first-paid|2", fact("first"));
        assertEquals("acceptance|passed|state-accept-passed|2", fact("acceptance"));
        assertEquals("final|received|state-final-paid|2", fact("final"));

        // 3) 动作日志轨迹：9 张卡（8 消费 + 1 取消）、8 次转发成功、无拒绝/失败
        String proj = "JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.project'))='" + pid + "'";
        assertEquals("9", auditCount("event_type='action.card_issue' AND " + proj),
                "期望 9 张卡（A-05 取消重开多 1 张）");
        assertEquals("8", auditCount("event_type='action.card_consumed' AND " + proj), "期望 8 次一次性消费");
        assertEquals("1", auditCount("event_type='action.card_cancelled' AND " + proj), "期望 1 次取消");
        assertEquals("8", auditCount("event_type='action.forward_ok' AND " + proj), "期望 8 次转发成功");
        assertEquals("0", auditCount("event_type IN ('action.gate_reject','action.forward_fail') AND " + proj),
                "全链不应有拒绝或转发失败");
        List<String> acts = new ArrayList<>();
        for (Map<String, Object> r : T.rows("SELECT JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.actionId')) AS action_id, "
                + "COUNT(*) c FROM t_audit_log WHERE user_id='" + T.TRACE_USER + "' AND session_id='" + SESSION
                + "' AND trace_id='" + TRACE + "' AND event_type='action.forward_ok' AND " + proj
                + " GROUP BY action_id ORDER BY action_id")) {
            acts.add(String.valueOf(r.get("action_id")));
        }
        assertEquals(List.of("A-01", "A-04", "A-05", "A-07", "A-08", "A-10", "A-11", "A-13"), acts,
                "8 次转发动作顺序");

        // 4) 经 onto_instances 从 Ontop 虚拟图读到终态（与业务库一致），并核对审计登记号
        String sparql = "PREFIX pm: <http://example.org/pmg#>\n"
                + "SELECT ?ss ?fs ?as ?fis ?ms WHERE { <" + P_PROJ + pid + "> pm:signingState ?ss ; "
                + "pm:firstPaymentState ?fs ; pm:acceptanceState ?as ; pm:finalPaymentState ?fis ; "
                + "pm:milestone ?ms }";
        ToolRes iq = host.tool("onto_instances", T.map("sparql", sparql,
                "operatorId", U_FZR, "tokenJti", J_FZR));
        assertFalse(iq.isError, iq.text);
        assertEquals(1, iq.body.path("rows").size(), iq.text);
        JsonNode row = iq.body.path("rows").get(0);
        assertTrue(row.path("ss").asText().endsWith("#state-sign-signed"), row.toString());
        assertTrue(row.path("fs").asText().endsWith("#state-first-paid"), row.toString());
        assertTrue(row.path("as").asText().endsWith("#state-accept-passed"), row.toString());
        assertTrue(row.path("fis").asText().endsWith("#state-final-paid"), row.toString());
        assertTrue(row.path("ms").asText().endsWith("#ms-final"), row.toString());
        String regNo = iq.body.path("regNo").asText("");
        assertFalse(regNo.isEmpty(), iq.text);
        assertEquals("1", auditCount("event_type='query.result' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.regNo'))='" + regNo + "' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.decision'))='allow' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.rowCount'))='1'"),
                "终态核验查询的审计应落库: " + regNo);
    }

    /** 取本轮交易下某域最新一条 external.receipt 事件的 state|ontoState|ver。 */
    private static String fact(String domain) {
        List<Map<String, Object>> rows = T.rows("SELECT "
                + "JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.state')) AS st, "
                + "JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ontoState')) AS onto, "
                + "JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.ver')) AS ver "
                + "FROM t_audit_log WHERE user_id='" + T.TRACE_USER + "' AND session_id='" + SESSION
                + "' AND trace_id='" + TRACE + "' AND event_type='external.receipt' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.domain'))='" + domain + "' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.projectId'))='" + pid + "' "
                + "ORDER BY biz_seq DESC LIMIT 1");
        if (rows.isEmpty()) return domain + "||||";
        Map<String, Object> r = rows.get(0);
        return domain + "|" + r.get("st") + "|" + r.get("onto") + "|" + r.get("ver");
    }
}
