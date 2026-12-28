package org.onto.mcp;

import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerAutoConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * onto_mcp stdio 服务（Spring AI MCP Server 1.1.8，T3-6）。
 * 传输与协议帧由 spring-ai-starter-mcp-server（STDIO）承载；
 * 6 工具 + 2 资源定义直接取自 ToolCatalog 金标准，业务回调复用 McpProtocol 薄适配。
 * 日志一律 stderr（logback-stderr.xml），stdout 仅 JSON-RPC 帧。
 */
@SpringBootApplication(exclude = McpServerAutoConfiguration.class)
public class McpServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(McpServerApplication.class, args);
    }

    @Bean
    ToolCatalog toolCatalog() throws IOException {
        Path queriesDir = resolveQueriesDir();
        if (queriesDir == null) {
            System.err.println("[mcp] queries dir not found (expected onto/conf/queries); resources/read will fail");
            queriesDir = Path.of(".");
        }
        return new ToolCatalog(queriesDir);
    }

    @Bean
    McpProtocol mcpProtocol(ToolCatalog catalog) {
        System.err.println("[mcp] started, t1=" + McpProtocol.T1_BASE + " t2=" + McpProtocol.T2_BASE
                + " t3=" + McpProtocol.T3_BASE + ", tools=" + catalog.toolNames.size());
        return new McpProtocol(catalog);
    }

    @Bean
    McpSyncServer mcpSyncServer(ToolCatalog catalog, McpProtocol protocol) {
        StdioServerTransportProvider transport = new StdioServerTransportProvider(
                new JacksonMcpJsonMapper(Backend.M)) {
            @Override
            public List<String> protocolVersions() {
                return List.of("2024-11-05", "2025-03-26", "2025-06-18");
            }
        };
        return McpServer.sync(transport)
                .serverInfo("onto_tools", "2.0.0")
                .capabilities(new McpSchema.ServerCapabilities(
                        null, null, null, null,
                        new McpSchema.ServerCapabilities.ResourceCapabilities(null, false),
                        new McpSchema.ServerCapabilities.ToolCapabilities(false)))
                .instructions(catalog.instructions())
                .tools(catalog.sdkTools(protocol::callTool))
                .resources(catalog.sdkResources())
                .build();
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
}
