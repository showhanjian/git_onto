package org.onto.ext;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.onto.common.DbConfig;
import org.onto.common.OntoExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * onto_connectors（T3-5a/b）：Spring Boot Web 单进程单端口 7311，
 * 以路径首段 {@code /{domain}/} 区分 contract / first / acceptance / final 四域回执，
 * 统一落 t_audit_log（external.receipt 事件）。
 *
 * <p>单端口路由约定（P4 收敛）：
 * <ul>
 *   <li>{@code GET /health}：全局健康（ok/service/domains）</li>
 *   <li>{@code GET /{domain}/health}：分域健康（ok/service/domain/system）</li>
 *   <li>{@code GET /{domain}/facts/{id}}：分域权威回执</li>
 *   <li>{@code POST /{domain}/contracts|receipts|acceptances/{id}/{verb}}：分域写动作</li>
 * </ul>
 * 四域回执统一只绑 127.0.0.1。
 */
@SpringBootApplication
public class OntoConnectorsApplication {
    private static final ObjectMapper M = new ObjectMapper();

    public static void main(String[] args) {
        SpringApplication.run(OntoConnectorsApplication.class, args);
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

    @RestController
    static class Bridge {
        private final Map<String, ExtHandler> handlers;
        private final int port;

        Bridge(ExtStore store, BizFactWriter facts, @Value("${server.port:7311}") int port) {
            this.handlers = domainHandlers(store, facts);
            this.port = port;
        }

        @RequestMapping("/**")
        public void dispatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            String path = req.getRequestURI();
            if ("/health".equals(path)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("ok", true);
                m.put("service", "onto_connectors");
                m.put("domains", new ArrayList<>(handlers.keySet()));
                m.put("port", port);
                resp.setStatus(200);
                resp.setContentType("application/json; charset=utf-8");
                resp.getWriter().write(M.writeValueAsString(m));
                return;
            }
            for (Map.Entry<String, ExtHandler> e : handlers.entrySet()) {
                String prefix = "/" + e.getKey();
                if (!path.equals(prefix) && !path.startsWith(prefix + "/")) continue;
                String rest = path.substring(prefix.length());
                final String inner = rest.isEmpty() ? "/" : rest;
                HttpServletRequest wrapped = new HttpServletRequestWrapper(req) {
                    @Override
                    public String getRequestURI() {
                        return inner;
                    }
                };
                e.getValue().handle(OntoExchange.of(wrapped, resp));
                return;
            }
            resp.setStatus(404);
            resp.setContentType("application/json; charset=utf-8");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", "rejected");
            m.put("code", "not_found");
            m.put("detail", Map.of("path", path));
            resp.getWriter().write(M.writeValueAsString(m));
        }
    }

    /** 域 → ExtHandler（port 已收敛为单端口，不再按域拆分监听）。 */
    private static Map<String, ExtHandler> domainHandlers(ExtStore store, BizFactWriter facts) {
        Map<String, ExtHandler> m = new LinkedHashMap<>();
        m.put("contract", new ExtHandler("contract", "contract",
                Map.of("draft", "state-sign-unsigned", "effective", "state-sign-signed", "void", "state-sign-void"),
                "effective", "draft", routes("contracts"), store, facts));
        m.put("first", new ExtHandler("first", "fund",
                Map.of("expecting", "state-first-unpaid", "received", "state-first-paid"),
                "received", "expecting", routes("receipts"), store, facts));
        m.put("acceptance", new ExtHandler("acceptance", "acceptance",
                Map.of("pending", "state-accept-pending", "passed", "state-accept-passed"),
                "passed", "pending", routes("acceptances"), store, facts));
        m.put("final", new ExtHandler("final", "fund",
                Map.of("expecting", "state-final-unpaid", "received", "state-final-paid"),
                "received", "expecting", routes("receipts"), store, facts));
        return m;
    }

    /** 把原型的多路由正则拆成 Map<regex, verb>（ExtHandler 逐条匹配）。 */
    private static Map<String, String> routes(String kind) {
        Map<String, String> m = new LinkedHashMap<>();
        if ("contracts".equals(kind)) {
            m.put("^/contracts/([^/]+)/draft$", "register");
            m.put("^/contracts/([^/]+)/amend$", "amend");
            m.put("^/contracts/([^/]+)/confirm$", "confirm");
            m.put("^/contracts/([^/]+)/void$", "void");
        } else if ("acceptances".equals(kind)) {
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
