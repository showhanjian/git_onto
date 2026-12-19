package org.onto.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * MCP_Server stdio 服务（T3-6）。
 * 换行分隔 JSON-RPC 2.0：只经 stdin 收消息、stdout 发响应；日志一律 stderr，避免污染协议流。
 * 工具 6 个（发现 2 + 执行 4）+ 资源 2 个（查询模板），全部是后端 HTTP 的薄适配。
 */
public class McpServerApplication {
    private static final ObjectMapper M = Backend.M;

    public static void main(String[] args) throws Exception {
        Path queriesDir = resolveQueriesDir();
        if (queriesDir == null) {
            logErr("queries dir not found (expected onto/conf/queries); resources/read will fail");
        }
        ToolCatalog catalog = new ToolCatalog(queriesDir == null ? Path.of(".") : queriesDir);
        McpProtocol protocol = new McpProtocol(catalog);
        logErr("started, t1=" + McpProtocol.T1_BASE + " t2=" + McpProtocol.T2_BASE
                + " t3=" + McpProtocol.T3_BASE + ", tools=" + catalog.toolNames.size()
                + ", queries=" + queriesDir);

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            JsonNode msg;
            try {
                msg = M.readTree(line);
            } catch (Exception e) {
                emit(errorMsg(-32700, "parse error"));
                continue;
            }
            if (msg.isArray()) {
                ArrayNode outs = M.createArrayNode();
                for (JsonNode item : msg) {
                    ObjectNode r = safeHandle(protocol, item);
                    if (r != null) outs.add(r);
                }
                if (outs.size() > 0) emit(outs);
            } else {
                ObjectNode out = safeHandle(protocol, msg);
                if (out != null) emit(out);
            }
        }
    }

    private static ObjectNode safeHandle(McpProtocol protocol, JsonNode msg) {
        try {
            return protocol.handle(msg);
        } catch (Exception e) {
            logErr("message handling failed: " + e);
            ObjectNode err = M.createObjectNode();
            err.put("jsonrpc", "2.0");
            if (msg.has("id") && !msg.get("id").isNull()) err.set("id", msg.get("id"));
            else err.putNull("id");
            ObjectNode eobj = err.putObject("error");
            eobj.put("code", -32603);
            eobj.put("message", String.valueOf(e.getMessage()));
            return err;
        }
    }

    private static ObjectNode errorMsg(int code, String message) {
        ObjectNode out = M.createObjectNode();
        out.put("jsonrpc", "2.0");
        out.putNull("id");
        ObjectNode e = out.putObject("error");
        e.put("code", code);
        e.put("message", message);
        return out;
    }

    private static Path resolveQueriesDir() {
        String env = System.getenv("MCP_QUERIES_DIR");
        List<String> candidates = new ArrayList<>();
        if (env != null && !env.isBlank()) candidates.add(env);
        candidates.add("onto/conf/queries");
        candidates.add("conf/queries");
        candidates.add("../conf/queries");
        candidates.add("../../conf/queries");
        for (String c : candidates) {
            Path p = Path.of(c);
            if (Files.isDirectory(p)) return p.toAbsolutePath().normalize();
        }
        return null;
    }

    private static void emit(JsonNode obj) {
        try {
            String s = M.writeValueAsString(obj) + "\n";
            System.out.write(s.getBytes(StandardCharsets.UTF_8));
            System.out.flush();
        } catch (IOException e) {
            logErr("emit failed: " + e);
        }
    }

    private static void logErr(String msg) {
        System.err.println("[mcp] " + msg);
        System.err.flush();
    }
}
