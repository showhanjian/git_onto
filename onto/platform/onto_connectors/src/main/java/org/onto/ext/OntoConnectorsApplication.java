package org.onto.ext;

import com.sun.net.httpserver.HttpServer;
import org.onto.common.DbConfig;

import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.Executors;

/**
 * onto_connectors（T3-5a/b）：单进程四端口 7311-7314，对应 contract/first/acceptance/final。
 * 四域回执统一落 t_audit_log（external.receipt 事件），只绑 127.0.0.1。
 */
public class OntoConnectorsApplication {
    private static final List<HttpServer> SERVERS = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        DbConfig db = DbConfig.load();
        ExtStore store = new ExtStore(db);
        BizFactWriter facts = new BizFactWriter(db);

        // domain → (port, system, stateMap, finalState, routes)
        Map<String, Object[]> cfg = new LinkedHashMap<>();
        cfg.put("contract", new Object[]{7311, "contract",
                Map.of("draft", "state-sign-unsigned", "effective", "state-sign-signed", "void", "state-sign-void"),
                "effective", routes("^/contracts/([^/]+)/(draft|amend|confirm|void)$")});
        cfg.put("first", new Object[]{7312, "fund",
                Map.of("expecting", "state-first-unpaid", "received", "state-first-paid"),
                "received", routes("^/receipts/([^/]+)/(expect|amend|confirm)$")});
        cfg.put("acceptance", new Object[]{7313, "acceptance",
                Map.of("pending", "state-accept-pending", "passed", "state-accept-passed"),
                "passed", routes("^/acceptances/([^/]+)/(create|amend|confirm)$")});
        cfg.put("final", new Object[]{7314, "fund",
                Map.of("expecting", "state-final-unpaid", "received", "state-final-paid"),
                "received", routes("^/receipts/([^/]+)/(expect|amend|confirm)$")});

        for (Map.Entry<String, Object[]> e : cfg.entrySet()) {
            String domain = e.getKey();
            Object[] c = e.getValue();
            int port = (int) c[0];
            String system = (String) c[1];
            @SuppressWarnings("unchecked") Map<String, String> stateMap = (Map<String, String>) c[2];
            String finalState = (String) c[3];
            @SuppressWarnings("unchecked") Map<String, String> routes = (Map<String, String>) c[4];
            String start = switch (domain) {
                case "contract" -> "draft";
                case "acceptance" -> "pending";
                default -> "expecting";
            };
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            s.createContext("/", new ExtHandler(domain, system, stateMap, finalState, start, routes, store, facts));
            s.setExecutor(Executors.newFixedThreadPool(4));
            s.start();
            SERVERS.add(s);
            System.out.println("ext-service " + domain + " started: 127.0.0.1:" + port);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> SERVERS.forEach(s -> s.stop(0))));
    }

    /** 把原型的多路由正则拆成 Map<regex, verb>（ExtHandler 逐条匹配）。 */
    private static Map<String, String> routes(String combined) {
        Map<String, String> m = new LinkedHashMap<>();
        if (combined.contains("contracts")) {
            m.put("^/contracts/([^/]+)/draft$", "register");
            m.put("^/contracts/([^/]+)/amend$", "amend");
            m.put("^/contracts/([^/]+)/confirm$", "confirm");
            m.put("^/contracts/([^/]+)/void$", "void");
        } else if (combined.contains("acceptances")) {
            m.put("^/acceptances/([^/]+)/create$", "register");
            m.put("^/acceptances/([^/]+)/amend$", "amend");
            m.put("^/acceptances/([^/]+)/confirm$", "confirm");
        } else {
            m.put("^/receipts/([^/]+)/expect$", "register");
            m.put("^/receipts/([^/]+)/amend$", "amend");
            m.put("^/receipts/([^/]+)/confirm$", "confirm");
        }
        return m;
    }
}
