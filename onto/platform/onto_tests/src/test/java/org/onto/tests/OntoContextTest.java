package org.onto.tests;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T4-1a onto_context 6 项（迁移自 graphdb/t1/test_t1_service.py，1:1）。
 * 连真实 Fuseki :3030（经 onto_context :7301）；T1.6 另起备选端口实例指向不可达定义库。
 */
class OntoContextTest {

    @Test
    void t1_1_healthFingerprint() {
        T.Res r = T.get(T.T1, "/health");
        assertEquals(200, r.status());
        assertEquals("onto_context", r.str("service"));
        assertTrue(r.body().path("reachable").asBoolean(), "reachable 应为 true");
        assertTrue(r.body().path("ok").asBoolean(), "ok 应为 true");
        assertFalse(r.str("version") == null || r.str("version").isEmpty(), "版本为空");
        assertTrue(String.valueOf(r.str("versionSource")).contains("fallback"), "版本来源未标注兜底: " + r.str("versionSource"));
    }

    @Test
    void t1_2_signFlowReturns4Rows() {
        String q = T.readRepo("onto/tests/queries/t1-sign-flow-full.rq");
        T.Res r = T.post(T.T1, "/onto/context", Map.of("sparql", q));
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals(4, r.integer("rowCount"));
        assertEquals(4, r.body().path("bindings").size());
        assertTrue(r.raw().contains("A-0"), "结果不含 A-0 前缀");
        assertTrue(r.body().path("elapsedMs").isIntegralNumber(), "elapsedMs 应为整数");
    }

    @Test
    void t1_3_emptyResultIsOk() {
        String q = "SELECT ?s WHERE { ?s a <http://example.org/pmg#NoSuchClass> } LIMIT 5";
        T.Res r = T.post(T.T1, "/onto/context", Map.of("sparql", q));
        assertEquals(200, r.status());
        assertEquals(0, r.integer("rowCount"));
        assertEquals(0, r.body().path("bindings").size());
    }

    @Test
    void t1_4_nonSelectRejected() {
        Map<String, String> bad = Map.of(
                "INSERT", "INSERT DATA { <http://example.org/x> <http://example.org/y> \"1\" }",
                "CONSTRUCT", "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o } LIMIT 1",
                "DELETE", "DELETE WHERE { ?s ?p ?o }",
                "ASK", "ASK { ?s ?p ?o }");
        for (Map.Entry<String, String> e : bad.entrySet()) {
            T.Res r = T.post(T.T1, "/onto/context", Map.of("sparql", e.getValue()));
            assertEquals(400, r.status(), e.getKey() + " 状态码应为 400");
            assertEquals("query_not_select", r.str("code"), e.getKey() + " code");
        }
    }

    @Test
    void t1_5_multipleStatementsRejected() {
        String two = "SELECT ?s WHERE { ?s ?p ?o } LIMIT 1 ;\nSELECT ?p WHERE { ?s ?p ?o } LIMIT 1";
        T.Res r = T.post(T.T1, "/onto/context", Map.of("sparql", two));
        assertEquals(400, r.status());
        assertEquals("query_not_single", r.str("code"));
        // 正向对照：单条内含分号（谓宾分隔/字符串字面量）不得误判
        String one = "PREFIX pm: <http://example.org/pmg#>\n"
                + "SELECT ?a ?x WHERE { pm:A-01 <http://example.org/pmg#guardedBy> ?g ; "
                + "<http://example.org/pmg#hasParameter> ?x . "
                + "BIND(\"a;b\" AS ?dummy) FILTER(?x != \"\") } LIMIT 3";
        T.Res ok = T.post(T.T1, "/onto/context", Map.of("sparql", one));
        assertEquals(200, ok.status(), "单条含分号被误判: code=" + ok.str("code"));
    }

    @Test
    void t1_6_unreachableRepoReturns503() throws Exception {
        int port = 7391;
        String base = "http://127.0.0.1:" + port;
        Process p = null;
        if (!T.waitUp(base, 1)) {
            p = T.spawnJar("onto_context.jar", Map.of(
                    "CD_PORT", String.valueOf(port),
                    "CD_DEF", "http://127.0.0.1:7299/repositories/pmg-def",
                    "CD_TIMEOUT_MS", "2000"));
            assertTrue(T.waitUp(base, 20), "不可达实例未起来（端口 " + port + "）");
        }
        try {
            T.Res r = T.call(base, "/onto/context", Map.of("sparql", "SELECT ?s WHERE { ?s ?p ?o } LIMIT 1"), 20);
            assertEquals(503, r.status());
            assertEquals("dependency_unavailable", r.str("code"));
            T.Res h = T.call(base, "/health", null, 20);
            assertEquals(200, h.status());
            assertFalse(h.body().path("reachable").asBoolean(), "reachable 应 false");
            assertFalse(h.body().path("ok").asBoolean(), "ok 应 false");
        } finally {
            T.stop(p);
        }
    }
}
