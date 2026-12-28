package org.onto.context;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.onto.common.OntoExchange;
import org.onto.common.SparqlHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * onto_context 服务（Spring Boot Web，端口 7301，只绑 127.0.0.1）。
 * GET  /health        → 服务名/定义库版本/可达性（与 svc-t1-health 字段一致）
 * POST /onto/context  → {sparql} → {bindings,rowCount,elapsedMs}（与 svc-t1-context 字段一致）
 * POST /labels        → 标签相似度（LabelIndex）
 * 守卫（common.SparqlGuard）+ 标签相似度保持原 Handler 逻辑不变。
 */
@SpringBootApplication
public class OntoContextApplication {
    public static final String SERVICE = "onto_context";
    public static final String DEF_URL = "http://127.0.0.1:3030/onto_def/sparql";

    public static void main(String[] args) {
        SpringApplication.run(OntoContextApplication.class, args);
    }

    @Bean
    SparqlHttpClient client(@Value("${CD_DEF:" + DEF_URL + "}") String defUrl,
                            @Value("${CD_TIMEOUT_MS:10000}") int timeout) {
        return new SparqlHttpClient(defUrl, SparqlHttpClient.EndpointKind.FUSEKI, timeout);
    }

    @Bean
    LabelIndex labelIndex(SparqlHttpClient client) {
        return new LabelIndex(client);
    }

    @Bean
    HealthHandler healthHandler(SparqlHttpClient client,
                                @Value("${CD_DEF:" + DEF_URL + "}") String defUrl) {
        return new HealthHandler(client, defUrl);
    }

    @Bean
    ContextHandler contextHandler(SparqlHttpClient client) {
        return new ContextHandler(client);
    }

    @Bean
    LabelHandler labelHandler(LabelIndex labelIndex) {
        return new LabelHandler(labelIndex);
    }

    /** Spring MVC 桥接：DispatcherServlet 接管路由，业务判定仍由原 Handler 承担。 */
    @RestController
    static class Bridge {
        private final HealthHandler health;
        private final ContextHandler context;
        private final LabelHandler label;

        Bridge(HealthHandler health, ContextHandler context, LabelHandler label) {
            this.health = health;
            this.context = context;
            this.label = label;
        }

        @RequestMapping(value = {"/health", "/onto/context", "/labels"})
        public void dispatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            OntoExchange ex = OntoExchange.of(req, resp);
            switch (ex.getRequestURI().getPath()) {
                case "/health" -> health.handle(ex);
                case "/onto/context" -> context.handle(ex);
                case "/labels" -> label.handle(ex);
                default -> resp.sendError(404);
            }
        }
    }
}
