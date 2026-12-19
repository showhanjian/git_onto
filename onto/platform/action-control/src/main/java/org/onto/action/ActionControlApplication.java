package org.onto.action;

import com.sun.net.httpserver.HttpServer;
import org.onto.common.DbConfig;
import org.onto.common.IdentityResolver;
import org.onto.common.SparqlHttpClient;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.concurrent.Executors;

/**
 * Action_Control 服务（端口 7303，只绑 127.0.0.1）。
 * G1 能力目录 + G2 参数校验 + G3 形状判据 + 13 动作转发 + 卡片状态机 + 授权码。
 */
public class ActionControlApplication {
    public static final String SERVICE = "pmg-t3-action";
    public static final String DEF_URL = "http://127.0.0.1:3030/onto-def/sparql";
    public static final String VKG_URL = "http://127.0.0.1:8080/sparql";
    private static final int DEFAULT_PORT = 7303;

    public static void main(String[] args) throws Exception {
        String defUrl = System.getenv().getOrDefault("AC_DEF", DEF_URL);
        String vkgUrl = System.getenv().getOrDefault("AC_VKG", VKG_URL);
        int timeout = Integer.parseInt(System.getenv().getOrDefault("AC_TIMEOUT_MS", "15000"));
        int PORT = Integer.parseInt(System.getenv().getOrDefault("AC_PORT", String.valueOf(DEFAULT_PORT)));
        SparqlHttpClient def = new SparqlHttpClient(defUrl, SparqlHttpClient.EndpointKind.FUSEKI, timeout);
        SparqlHttpClient vkg = new SparqlHttpClient(vkgUrl, SparqlHttpClient.EndpointKind.ONTOP, timeout);

        ActionSpec spec = new ActionSpec(def);
        Gate gate = new Gate(def);
        ShapeGate shapes = new ShapeGate(def, vkg);
        DbConfig cfg = DbConfig.load();
        IdentityResolver identity = new IdentityResolver(cfg);
        CardStore cards = new CardStore(cfg);
        Path bindingPath = Path.of("onto", "conf", "binding.json");
        if (!java.nio.file.Files.exists(bindingPath)) bindingPath = Path.of("conf", "binding.json");
        Binding binding = new Binding(bindingPath);

        ActionHandler handler = new ActionHandler(spec, gate, shapes, identity, cards, binding);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        server.createContext("/", handler);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("action-control started: 127.0.0.1:" + PORT
                + " actions=" + spec.count() + " def=" + defUrl);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            identity.close();
        }));
    }
}
