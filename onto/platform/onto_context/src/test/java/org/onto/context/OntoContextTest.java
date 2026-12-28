package org.onto.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.boot.web.context.WebServerApplicationContext;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** T3-2a/b：onto_context 端点（连真实 Fuseki:3030）响应级测试。 */
class OntoContextTest {
    private static ConfigurableApplicationContext ctx;
    private static int PORT;
    private static final ObjectMapper M = new ObjectMapper();

    @BeforeAll
    static void start() throws Exception {
        ctx = new SpringApplicationBuilder(OntoContextApplication.class)
                .run("--server.port=0", "--CD_DEF=http://127.0.0.1:3030/onto_def/sparql");
        PORT = ((WebServerApplicationContext) ctx).getWebServer().getPort();
    }

    @AfterAll
    static void stop() {
        if (ctx != null) ctx.close();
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
        assertEquals("onto_context", r.path("service").asText());
        assertEquals("4.0.0", r.path("version").asText());
        assertTrue(r.path("reachable").asBoolean());
    }

    @Test
    void contextGoldenQuery() throws Exception {
        String q = "PREFIX pm: <http://example.org/pmg#> SELECT ?a ?n WHERE { ?a a pm:Action . "
                + "OPTIONAL { ?a pm:actionName ?n } } ORDER BY ?a LIMIT 20";
        JsonNode r = post("/onto/context", M.writeValueAsString(java.util.Map.of("sparql", q)));
        assertEquals(14, r.path("rowCount").asInt());
        assertTrue(r.path("bindings").isArray());
        assertTrue(r.has("elapsedMs"));
    }

    @Test
    void contextRejectsUpdate() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + "/onto/context").openConnection(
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
