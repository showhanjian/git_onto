package org.onto.action;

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
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * onto_actions 服务（Spring Boot Web，端口 7303，只绑 127.0.0.1）。
 * G1 能力目录 + G2 参数校验 + G3 形状判据 + 13 动作转发 + 卡片状态机 + 授权码。
 * 判据每请求实时从本体加载（判据跟随本体），启动期只做一次可达性探针。
 */
@SpringBootApplication
public class OntoActionsApplication {
    public static final String SERVICE = "onto_actions";
    public static final String DEF_URL = "http://127.0.0.1:3030/onto_def/sparql";
    public static final String VKG_URL = "http://127.0.0.1:7302/sparql";

    public static void main(String[] args) {
        SpringApplication.run(OntoActionsApplication.class, args);
    }

    @Bean
    SparqlHttpClient def(@Value("${AC_DEF:" + DEF_URL + "}") String defUrl,
                         @Value("${AC_TIMEOUT_MS:15000}") int timeout) {
        return new SparqlHttpClient(defUrl, SparqlHttpClient.EndpointKind.FUSEKI, timeout);
    }

    @Bean
    SparqlHttpClient vkg(@Value("${AC_VKG:" + VKG_URL + "}") String vkgUrl,
                         @Value("${AC_TIMEOUT_MS:15000}") int timeout) {
        return new SparqlHttpClient(vkgUrl, SparqlHttpClient.EndpointKind.ONTOP, timeout);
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
    Binding binding() {
        Path bindingPath = Path.of("onto", "conf", "binding.json");
        if (!Files.exists(bindingPath)) bindingPath = Path.of("conf", "binding.json");
        return new Binding(bindingPath);
    }

    @Bean
    ActionHandler actionHandler(@Qualifier("def") SparqlHttpClient def,
                                @Qualifier("vkg") SparqlHttpClient vkg,
                                IdentityResolver identity, DbConfig cfg, Binding binding) {
        return new ActionHandler(def, vkg, identity, new CardStore(cfg), binding);
    }

    @RestController
    static class Bridge {
        private final ActionHandler handler;

        Bridge(ActionHandler handler) {
            this.handler = handler;
        }

        @RequestMapping("/**")
        public void dispatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            handler.handle(OntoExchange.of(req, resp));
        }
    }
}
