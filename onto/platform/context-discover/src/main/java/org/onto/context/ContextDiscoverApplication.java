package org.onto.context;

import com.sun.net.httpserver.HttpServer;
import org.onto.common.SparqlHttpClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/**
 * Context_Discover 服务（端口 7301，只绑 127.0.0.1）。
 * GET  /health   → 服务名/定义库版本/可达性（与 svc-t1-health 字段一致）
 * POST /context  → {sparql} → {bindings,rowCount,elapsedMs}（与 svc-t1-context 字段一致）
 * T3-2b：守卫（common.SparqlGuard）+ 标签相似度（LabelIndex）。
 */
public class ContextDiscoverApplication {
    public static final String SERVICE = "pmg-t1-context";
    public static final String DEF_URL = "http://127.0.0.1:3030/onto-def/sparql";
    private static final int DEFAULT_PORT = 7301;

    public static void main(String[] args) throws Exception {
        String defUrl = System.getenv().getOrDefault("CD_DEF", DEF_URL);
        int timeout = Integer.parseInt(System.getenv().getOrDefault("CD_TIMEOUT_MS", "10000"));
        int PORT = Integer.parseInt(System.getenv().getOrDefault("CD_PORT", String.valueOf(DEFAULT_PORT)));
        SparqlHttpClient client = new SparqlHttpClient(defUrl, SparqlHttpClient.EndpointKind.FUSEKI, timeout);
        LabelIndex labelIndex = new LabelIndex(client);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        server.createContext("/health", new HealthHandler(client, defUrl));
        server.createContext("/context", new ContextHandler(client));
        server.createContext("/labels", new LabelHandler(labelIndex));
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("context-discover started: 127.0.0.1:" + PORT + " def=" + defUrl);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
    }
}
