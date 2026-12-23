package org.onto.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** T3-6：MCP 协议握手/工具清单/资源模板/错误码（与金标准 svc-mcp-handshake 对齐）。 */
class McpServerTest {
    private static final ObjectMapper M = new ObjectMapper();
    private static McpProtocol protocol;
    private static Path queriesDir;

    @BeforeAll
    static void setUp() throws Exception {
        queriesDir = Path.of("..", "..", "conf", "queries").toAbsolutePath().normalize();
        assertTrue(Files.isDirectory(queriesDir), "queries dir missing: " + queriesDir);
        protocol = new McpProtocol(new ToolCatalog(queriesDir));
    }

    private static JsonNode goldenHandshake() throws Exception {
        Path p = Path.of("docs", "migration", "baseline", "svc-mcp-handshake.json");
        if (!Files.exists(p)) p = Path.of("..", "..", "docs", "migration", "baseline", "svc-mcp-handshake.json");
        return M.readTree(Files.readAllBytes(p)).path("result");
    }

    private static ObjectNode call(String method, Object params) {
        ObjectNode msg = M.createObjectNode();
        msg.put("jsonrpc", "2.0");
        msg.put("id", 1);
        msg.put("method", method);
        if (params != null) msg.set("params", M.valueToTree(params));
        return protocol.handle(msg);
    }

    @Test
    void initializeMatchesGolden() throws Exception {
        ObjectNode resp = call("initialize", java.util.Map.of("protocolVersion", "2024-11-05"));
        JsonNode result = resp.get("result");
        JsonNode golden = goldenHandshake().get("initialize");
        assertEquals(golden, result, "initialize 字段须与金标准逐字段一致");
        // 协议协商：支持 2025-03-26，未知版本回退 2024-11-05
        assertEquals("2025-03-26",
                call("initialize", java.util.Map.of("protocolVersion", "2025-03-26")).get("result").get("protocolVersion").asText());
        assertEquals("2024-11-05",
                call("initialize", java.util.Map.of("protocolVersion", "1999-01-01")).get("result").get("protocolVersion").asText());
    }

    @Test
    void toolsListMatchesGolden() throws Exception {
        JsonNode golden = goldenHandshake().get("tools");
        JsonNode tools = call("tools/list", null).get("result").get("tools");
        assertEquals(6, tools.size());
        assertEquals(golden.size(), tools.size());
        for (int i = 0; i < golden.size(); i++) {
            assertEquals(golden.get(i), tools.get(i), "工具定义须与金标准一致: " + golden.get(i).path("name").asText());
        }
    }

    @Test
    void resourcesListAndReadMatchGolden() throws Exception {
        JsonNode golden = goldenHandshake().get("resources");
        JsonNode resources = call("resources/list", null).get("result").get("resources");
        assertEquals(golden.size(), resources.size());
        for (int i = 0; i < golden.size(); i++) {
            assertEquals(golden.get(i), resources.get(i), "资源元数据须与金标准一致");
        }
        // resources/read 取回 templates 原文
        String actionsUri = "onto://queries/actions";
        JsonNode r = call("resources/read", java.util.Map.of("uri", actionsUri)).get("result");
        String text = r.get("contents").get(0).get("text").asText();
        assertEquals(Files.readString(queriesDir.resolve("actions.rq"), StandardCharsets.UTF_8), text);
        assertEquals("application/sparql-query", r.get("contents").get(0).get("mimeType").asText());
        String fieldsUri = "onto://queries/action-fields";
        String ftext = call("resources/read", java.util.Map.of("uri", fieldsUri))
                .get("result").get("contents").get(0).get("text").asText();
        assertTrue(ftext.contains("A-05"), "action-fields 模板应含 A-05 可替换示例");
        // 未知 URI -> -32602
        JsonNode err = call("resources/read", java.util.Map.of("uri", "onto://queries/nope")).get("error");
        assertEquals(-32602, err.get("code").asInt());
    }

    @Test
    void rpcErrorCodes() {
        // 未知工具 -> -32601
        ObjectNode unknown = call("tools/call", java.util.Map.of("name", "onto_nope", "arguments", java.util.Map.of()));
        assertEquals(-32601, unknown.get("error").get("code").asInt());
        // 缺必填参数 -> -32602
        ObjectNode missing = call("tools/call", java.util.Map.of("name", "onto_actions",
                "arguments", java.util.Map.of("actionId", "A-01")));
        assertEquals(-32602, missing.get("error").get("code").asInt());
        assertTrue(missing.get("error").get("message").asText().contains("operatorId"));
        // onto_card_view 非法 op -> -32602
        ObjectNode badOp = call("tools/call", java.util.Map.of("name", "onto_card_view",
                "arguments", java.util.Map.of("op", "list2")));
        assertEquals(-32602, badOp.get("error").get("code").asInt());
        // onto_card_view list 缺 operatorId -> -32602
        ObjectNode noOp = call("tools/call", java.util.Map.of("name", "onto_card_view",
                "arguments", java.util.Map.of("op", "list")));
        assertEquals(-32602, noOp.get("error").get("code").asInt());
        // onto_card_view view 缺 cardId -> -32602
        ObjectNode noCard = call("tools/call", java.util.Map.of("name", "onto_card_view",
                "arguments", java.util.Map.of("op", "view")));
        assertEquals(-32602, noCard.get("error").get("code").asInt());
        // 未知方法 -> -32601
        assertEquals(-32601, call("no/such/method", null).get("error").get("code").asInt());
        // 通知不应答
        ObjectNode notif = M.createObjectNode();
        notif.put("jsonrpc", "2.0");
        notif.put("method", "notifications/initialized");
        assertNull(protocol.handle(notif));
        // ping -> {}
        ObjectNode ping = call("ping", null);
        assertTrue(ping.has("result"));
        assertEquals(0, ping.get("result").size());
    }
}
