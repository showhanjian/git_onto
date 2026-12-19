package org.onto.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.onto.common.SparqlHttpClient;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** T3-2a/b：context-discover 端点（连真实 Fuseki:3030）响应级测试。 */
class ContextDiscoverTest {
    private static HttpServer server;
    private static final int PORT = 17301;
    private static final ObjectMapper M = new ObjectMapper();

    @BeforeAll
    static void start() throws Exception {
        SparqlHttpClient client = new SparqlHttpClient(
                "http://127.0.0.1:3030/onto-def/sparql", SparqlHttpClient.EndpointKind.FUSEKI, 10000);
        LabelIndex labels = new LabelIndex(client);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        server.createContext("/health", new HealthHandler(client, "http://127.0.0.1:7200/repositories/pmg-def"));
        server.createContext("/context", new ContextHandler(client));
        server.createContext("/labels", new LabelHandler(labels));
        server.start();
    }

    @AfterAll
    static void stop() {
        if (server != null) server.stop(0);
    }

    private static JsonNode get(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + path).openConnection(
                java.net.Proxy.NO_PROXY);
        c.setRequestMethod("GET");
        assertEquals(200, c.getResponseCode());
        return M.readTree(read(c.getInputStream()));
    }

    private static JsonNode post(String path, String json) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + path).openConnection(
                java.net.Proxy.NO_PROXY);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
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
    void healthFields() throws Exception {
        JsonNode r = get("/health");
        assertTrue(r.path("ok").asBoolean());
        assertEquals("pmg-t1-context", r.path("service").asText());
        assertEquals("4.0.0", r.path("version").asText());
        assertTrue(r.path("reachable").asBoolean());
    }

    @Test
    void contextGoldenQuery() throws Exception {
        String q = "PREFIX pm: <http://example.org/pmg#> SELECT ?a ?n WHERE { ?a a pm:Action . "
                + "OPTIONAL { ?a pm:actionName ?n } } ORDER BY ?a LIMIT 20";
        JsonNode r = post("/context", M.writeValueAsString(java.util.Map.of("sparql", q)));
        assertEquals(14, r.path("rowCount").asInt());
        assertTrue(r.path("bindings").isArray());
        assertTrue(r.has("elapsedMs"));
    }

    @Test
    void contextRejectsUpdate() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + "/context").openConnection(
                java.net.Proxy.NO_PROXY);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream os = c.getOutputStream()) {
            os.write("{\"sparql\":\"INSERT DATA { <a> <b> <c> }\"}".getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(400, c.getResponseCode());
        JsonNode err = M.readTree(read(c.getErrorStream()));
        // 语句安全闸门细分码（T4-1a 对齐）：非 SELECT 归 query_not_select
        assertEquals("query_not_select", err.path("code").asText());
    }

    @Test
    void labelTop5Hit() throws Exception {
        JsonNode r = post("/labels", "{\"intent\":\"签约登记\",\"topN\":5}");
        assertEquals(5, r.path("count").asInt());
        boolean hit = false;
        for (JsonNode h : r.path("hits")) {
            if ("A-01".equals(h.path("documentID").asText())) hit = true;
            assertTrue(h.path("score").isNumber());
        }
        assertTrue(hit, "签约登记 top-5 应命中 A-01");
    }
}
