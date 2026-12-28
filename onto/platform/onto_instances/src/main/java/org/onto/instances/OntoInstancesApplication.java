package org.onto.instances;

import com.sun.net.httpserver.HttpServer;
import org.onto.common.DbConfig;
import org.onto.common.IdentityResolver;
import org.onto.common.SparqlHttpClient;

import java.net.InetSocketAddress;
import java.util.concurrent.Executors;

/**
 * onto_instances 服务（端口 7302，只绑 127.0.0.1）。
 * GET  /health    → 服务名/双端点版本/角色声明（与 svc-t2-health 字段一致）
 * POST /instances → {regNo,rows,rowCount}（与 svc-t2-instances 字段一致）
 */
public class OntoInstancesApplication {
    public static final String SERVICE = "onto_instances";
    public static final String VKG_URL = "http://127.0.0.1:7302/sparql";
    public static final String DEF_URL = "http://127.0.0.1:3030/onto_def/sparql";
    private static final int DEFAULT_PORT = 7302;

    public static void main(String[] args) throws Exception {
        String vkgUrl = System.getenv().getOrDefault("IQ_VKG", VKG_URL);
        String defUrl = System.getenv().getOrDefault("IQ_DEF", DEF_URL);
        int timeout = Integer.parseInt(System.getenv().getOrDefault("IQ_TIMEOUT_MS", "15000"));
        int PORT = Integer.parseInt(System.getenv().getOrDefault("IQ_PORT", String.valueOf(DEFAULT_PORT)));
        SparqlHttpClient vkg = new SparqlHttpClient(vkgUrl, SparqlHttpClient.EndpointKind.ONTOP, timeout);
        SparqlHttpClient def = new SparqlHttpClient(defUrl, SparqlHttpClient.EndpointKind.FUSEKI, timeout);
        DbConfig cfg = DbConfig.load();
        IdentityResolver identity = new IdentityResolver(cfg);
        AuditWriter audit = new AuditWriter(cfg);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        server.createContext("/health", new HealthHandler(def, vkgUrl, defUrl));
        server.createContext("/sparql", new VkgSparqlHandler());
        server.createContext("/onto/instances", new QueryHandler(vkg, def, identity, audit, new GateConfig(cfg)));
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("onto_instances started: 127.0.0.1:" + PORT + " vkg=" + vkgUrl + " def=" + defUrl);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            identity.close();
        }));
    }
}
