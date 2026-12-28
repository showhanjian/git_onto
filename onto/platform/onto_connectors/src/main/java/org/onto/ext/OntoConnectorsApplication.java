package org.onto.ext;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.startup.Tomcat;
import org.onto.common.DbConfig;
import org.onto.common.OntoExchange;
import org.onto.extbridge.DomainBridge;
import org.onto.extbridge.DomainMvcConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * onto_connectors（T3-5a/b）：Spring Boot Web 单进程四端口 7311-7314，
 * 对应 contract/first/acceptance/final 四域回执，统一落 t_audit_log（external.receipt 事件）。
 *
 * <p>7311 由 Spring Boot 主上下文托管；7312-7314 由同 JVM 内三个独立 Spring MVC
 * 子上下文（DispatcherServlet + Tomcat）托管，保持 P3 端口契约不变（P4 再收敛为单端口）。
 * 四域回执统一只绑 127.0.0.1。
 */
@SpringBootApplication
public class OntoConnectorsApplication {
    private static final List<DomainTomcat> EXTRA = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        org.springframework.context.ConfigurableApplicationContext ctx =
                SpringApplication.run(OntoConnectorsApplication.class, args);

        ExtStore store = ctx.getBean(ExtStore.class);
        BizFactWriter facts = ctx.getBean(BizFactWriter.class);
        Map<String, Object[]> cfg = domainConfig();

        for (Map.Entry<String, Object[]> e : cfg.entrySet()) {
            String domain = e.getKey();
            Object[] c = e.getValue();
            int port = (int) c[0];
            if (port == 7311) continue; // 主上下文已托管 contract 域
            String system = (String) c[1];
            @SuppressWarnings("unchecked") Map<String, String> stateMap = (Map<String, String>) c[2];
            String finalState = (String) c[3];
            @SuppressWarnings("unchecked") Map<String, String> routes = (Map<String, String>) c[4];
            String start = switch (domain) {
                case "contract" -> "draft";
                case "acceptance" -> "pending";
                default -> "expecting";
            };
            ExtHandler handler = new ExtHandler(domain, system, stateMap, finalState, start, routes, store, facts);
            EXTRA.add(new DomainTomcat(port, handler));
            System.out.println("ext-service " + domain + " started: 127.0.0.1:" + port);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (DomainTomcat t : EXTRA) t.stop();
            EXTRA.clear();
        }));
    }

    @Bean
    DbConfig dbConfig() {
        return DbConfig.load();
    }

    @Bean
    ExtStore extStore(DbConfig db) {
        return new ExtStore(db);
    }

    @Bean
    BizFactWriter bizFactWriter(DbConfig db) {
        return new BizFactWriter(db);
    }

    @Bean
    ExtHandler contractHandler(ExtStore store, BizFactWriter facts) {
        Object[] c = domainConfig().get("contract");
        @SuppressWarnings("unchecked") Map<String, String> stateMap = (Map<String, String>) c[2];
        @SuppressWarnings("unchecked") Map<String, String> routes = (Map<String, String>) c[4];
        return new ExtHandler("contract", (String) c[1], stateMap, (String) c[3], "draft",
                routes, store, facts);
    }

    @RestController
    static class Bridge {
        private final ExtHandler handler;

        Bridge(ExtHandler handler) {
            this.handler = handler;
        }

        @RequestMapping("/**")
        public void dispatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            handler.handle(OntoExchange.of(req, resp));
        }
    }

    /** 在同 JVM 内以独立 Spring MVC 子上下文 + 嵌入式 Tomcat 承载额外端口。 */
    private static final class DomainTomcat {
        private final Tomcat tomcat;

        DomainTomcat(int port, ExtHandler handler) {
            tomcat = new Tomcat();
            tomcat.setBaseDir(System.getProperty("java.io.tmpdir") + "/onto-ext-" + port);
            tomcat.setHostname("127.0.0.1");
            tomcat.setPort(port);
            tomcat.getConnector(); // Tomcat 10 需显式创建 Connector，否则 start() 不监听端口
            Context context = tomcat.addContext("", null);
            GenericWebApplicationContext child = new GenericWebApplicationContext();
            child.setServletContext(context.getServletContext());
            child.registerBean(ExtHandler.class, () -> handler);
            new AnnotatedBeanDefinitionReader(child).register(DomainMvcConfig.class, DomainBridge.class);
            child.refresh();
            Tomcat.addServlet(context, "dispatcher", new DispatcherServlet(child)).setLoadOnStartup(1);
            context.addServletMappingDecoded("/*", "dispatcher");
            try {
                tomcat.start();
            } catch (LifecycleException e) {
                throw new IllegalStateException("ext-service 端口 " + port + " 启动失败", e);
            }
        }

        void stop() {
            try {
                tomcat.stop();
                tomcat.destroy();
            } catch (LifecycleException ignored) {
            }
        }
    }

    /** domain → (port, system, stateMap, finalState, routes) */
    private static Map<String, Object[]> domainConfig() {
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
        return cfg;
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
