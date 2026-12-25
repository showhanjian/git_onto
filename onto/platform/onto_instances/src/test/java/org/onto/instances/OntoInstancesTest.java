package org.onto.instances;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.onto.common.DbConfig;
import org.onto.common.IdentityResolver;
import org.onto.common.SparqlHttpClient;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** T3-3a/b/c：onto_instances 端点（连真实 Ontop:8080 + Fuseki:3030 + onto 库）。 */
class OntoInstancesTest {
    private static HttpServer server;
    private static final int PORT = 17302;
    private static final ObjectMapper M = new ObjectMapper();
    private static final String TOKEN = "jti-fzr01-test";
    private static final String USER = "fzr01";

    @BeforeAll
    static void start() throws Exception {
        SparqlHttpClient vkg = new SparqlHttpClient(
                "http://127.0.0.1:8080/sparql", SparqlHttpClient.EndpointKind.ONTOP, 15000);
        SparqlHttpClient def = new SparqlHttpClient(
                "http://127.0.0.1:3030/onto_def/sparql", SparqlHttpClient.EndpointKind.FUSEKI, 15000);
        DbConfig cfg = DbConfig.load();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        server.createContext("/health", new HealthHandler(def, "http://127.0.0.1:8080/sparql",
                "http://127.0.0.1:3030/onto_def/sparql"));
        server.createContext("/onto/instances", new QueryHandler(vkg, def,
                new IdentityResolver(cfg), new AuditWriter(cfg), new GateConfig(cfg)));
        server.start();
    }

    @AfterAll
    static void stop() {
        if (server != null) server.stop(0);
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
