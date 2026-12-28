package org.onto.instances;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** T3-3a/b/c：onto_instances 端点（连真实内嵌 VKG :7302 + Fuseki :3030 + onto 库）。 */
class OntoInstancesTest {
    private static ConfigurableApplicationContext ctx;
    private static int PORT;
    private static final ObjectMapper M = new ObjectMapper();
    private static final String TOKEN = "jti-fzr01-test";
    private static final String USER = "fzr01";

    @BeforeAll
    static void start() throws Exception {
        ctx = new SpringApplicationBuilder(OntoInstancesApplication.class)
                .run("--server.port=0",
                        "--IQ_VKG=http://127.0.0.1:7302/sparql",
                        "--IQ_DEF=http://127.0.0.1:3030/onto_def/sparql");
        PORT = ((WebServerApplicationContext) ctx).getWebServer().getPort();
    }

    @AfterAll
    static void stop() {
        if (ctx != null) ctx.close();
    }

    private static JsonNode post(String path, String json) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + path)
                .openConnection(Proxy.NO_PROXY);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("X-Onto-User-Id", "fzr01");
        c.setRequestProperty("X-Onto-Session-Id", "instances-unit-session");
        c.setRequestProperty("X-Onto-Trace-Id", "instances-unit-trace");
        try (OutputStream os = c.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return M.readTree(read(c.getInputStream()));
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    void healthRoles() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + "/health")
                .openConnection(Proxy.NO_PROXY);
        assertEquals(200, c.getResponseCode());
        JsonNode r = M.readTree(read(c.getInputStream()));
        assertEquals("onto_instances", r.path("service").asText());
        assertEquals(3, r.path("queryRoles").size());
        assertEquals("4.0.0", r.path("ontologyVersion").asText());
    }

    @Test
    void instancesGoldenQuery() throws Exception {
        String q = "SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }";
        String body = M.writeValueAsString(Map.of("sparql", q, "operatorId", USER, "tokenJti", TOKEN));
        JsonNode r = post("/onto/instances", body);
        assertEquals(26, r.path("regNo").asText().length());
        assertEquals(1, r.path("rowCount").asInt());
        // 响应 rows 为扁平化行 {var:value}（与 svc-t2-instances 金标准一致）
        // 金标准取业务库 t_project 当前行数（含验证遗留行）
        assertEquals("53", r.path("rows").get(0).path("c").asText());
    }

    @Test
    void operatorMismatchRejected() throws Exception {
        String q = "SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }";
        String body = M.writeValueAsString(Map.of("sparql", q, "operatorId", "__wrong__", "tokenJti", TOKEN));
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + "/onto/instances")
                .openConnection(Proxy.NO_PROXY);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("X-Onto-User-Id", "fzr01");
        c.setRequestProperty("X-Onto-Session-Id", "instances-unit-session");
        c.setRequestProperty("X-Onto-Trace-Id", "instances-unit-trace");
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(401, c.getResponseCode());
        JsonNode err = M.readTree(read(c.getErrorStream()));
        assertEquals("unauthorized", err.path("code").asText());
    }

    @Test
    void rewriteNotExists() {
        String q = "PREFIX pm: <http://example.org/pmg#> "
                + "SELECT ?p WHERE { ?p a pm:Project . FILTER NOT EXISTS { ?p pm:milestone ?m } }";
        QueryRewriter.Result r = QueryRewriter.rewrite(q);
        assertTrue(r.rewritten);
        assertTrue(r.query.contains("OPTIONAL"));
        assertTrue(r.query.contains("!BOUND"));
        assertFalse(r.query.toUpperCase().contains("NOT EXISTS"));

        String plain = "SELECT ?s WHERE { ?s ?p ?o }";
        assertFalse(QueryRewriter.rewrite(plain).rewritten);
    }
}
