package org.onto.instances;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.onto.common.DbConfig;
import org.onto.common.IdentityResolver;
import org.onto.common.OntoExchange;
import org.onto.common.SparqlHttpClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * onto_instances 服务（Spring Boot Web，端口 7302，只绑 127.0.0.1）。
 * GET  /health           → 服务名/双端点版本/角色声明（与 svc-t2-health 字段一致）
 * POST /sparql           → T2 内嵌 VKG（ontop-rdf4j 5.5.0）的 SPARQL 1.1 JSON 端点
 * POST /onto/instances   → {regNo,rows,rowCount}（与 svc-t2-instances 字段一致）
 * 令牌解析、A-14 准入、审计留痕由 QueryHandler 原逻辑承担。
 */
@SpringBootApplication
public class OntoInstancesApplication {
    public static final String SERVICE = "onto_instances";
    public static final String VKG_URL = "http://127.0.0.1:7302/sparql";
    public static final String DEF_URL = "http://127.0.0.1:3030/onto_def/sparql";

    public static void main(String[] args) {
        SpringApplication.run(OntoInstancesApplication.class, args);
    }

    @Bean
    DbConfig dbConfig() {
        return DbConfig.load();
    }

    @Bean(destroyMethod = "close")
    IdentityResolver identityResolver(DbConfig cfg) {
        return new IdentityResolver(cfg);
    }

    @Bean
    SparqlHttpClient vkg(@Value("${IQ_VKG:" + VKG_URL + "}") String vkgUrl,
                         @Value("${IQ_TIMEOUT_MS:15000}") int timeout) {
        return new SparqlHttpClient(vkgUrl, SparqlHttpClient.EndpointKind.ONTOP, timeout);
    }

    @Bean
    SparqlHttpClient def(@Value("${IQ_DEF:" + DEF_URL + "}") String defUrl,
                         @Value("${IQ_TIMEOUT_MS:15000}") int timeout) {
        return new SparqlHttpClient(defUrl, SparqlHttpClient.EndpointKind.FUSEKI, timeout);
    }

    @Bean
    HealthHandler healthHandler(@Qualifier("def") SparqlHttpClient def,
                                @Value("${IQ_VKG:" + VKG_URL + "}") String vkgUrl,
                                @Value("${IQ_DEF:" + DEF_URL + "}") String defUrl) {
        return new HealthHandler(def, vkgUrl, defUrl);
    }

    @Bean
    VkgSparqlHandler vkgSparqlHandler() {
        return new VkgSparqlHandler();
    }

    @Bean
    QueryHandler queryHandler(@Qualifier("vkg") SparqlHttpClient vkg,
                              @Qualifier("def") SparqlHttpClient def,
                              IdentityResolver identity, DbConfig cfg) {
        return new QueryHandler(vkg, def, identity, new AuditWriter(cfg), new GateConfig(cfg));
    }

    @RestController
    static class Bridge {
        private final HealthHandler health;
        private final VkgSparqlHandler vkg;
        private final QueryHandler query;

        Bridge(HealthHandler health, VkgSparqlHandler vkg, QueryHandler query) {
            this.health = health;
            this.vkg = vkg;
            this.query = query;
        }

        @RequestMapping(value = {"/health", "/sparql", "/onto/instances"})
        public void dispatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            OntoExchange ex = OntoExchange.of(req, resp);
            switch (ex.getRequestURI().getPath()) {
                case "/health" -> health.handle(ex);
                case "/sparql" -> vkg.handle(ex);
                case "/onto/instances" -> query.handle(ex);
                default -> resp.sendError(404);
            }
        }
    }
}
