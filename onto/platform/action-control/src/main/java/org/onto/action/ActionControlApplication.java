package org.onto.action;

import com.sun.net.httpserver.HttpServer;
import org.onto.common.DbConfig;
import org.onto.common.IdentityResolver;
import org.onto.common.SparqlHttpClient;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;

/**
 * Action_Control 服务（端口 7303，只绑 127.0.0.1）。
 * G1 能力目录 + G2 参数校验 + G3 形状判据 + 13 动作转发 + 卡片状态机 + 授权码。
 * 判据每请求实时从本体加载（判据跟随本体），启动期只做一次可达性探针。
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
        // 兼容启动脚本旧变量名（CD_PORT 同义），默认 7303
        int port = Integer.parseInt(System.getenv().getOrDefault("AC_PORT",
                System.getenv().getOrDefault("T3_PORT", String.valueOf(DEFAULT_PORT))));
        SparqlHttpClient def = new SparqlHttpClient(defUrl, SparqlHttpClient.EndpointKind.FUSEKI, timeout);
        SparqlHttpClient vkg = new SparqlHttpClient(vkgUrl, SparqlHttpClient.EndpointKind.ONTOP, timeout);

        DbConfig cfg = DbConfig.load();
        IdentityResolver identity = new IdentityResolver(cfg);
        CardStore cards = new CardStore(cfg);
        Path bindingPath = Path.of("onto", "conf", "binding.json");
        if (!Files.exists(bindingPath)) bindingPath = Path.of("conf", "binding.json");
        Binding binding = new Binding(bindingPath);

        int nAct = -1;
        try {
            nAct = Spec.load(def, vkg).kineticActions().size();
        } catch (Exception ignored) {
            // 启动探针失败不阻断启动；请求期 fail-closed 503
        }

        ActionHandler handler = new ActionHandler(def, vkg, identity, cards, binding);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", handler);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("T3 gate on http://127.0.0.1:" + port + " actions=" + nAct
                + " (spec: realtime per request) def=" + defUrl);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            identity.close();
        }));
    }
}
