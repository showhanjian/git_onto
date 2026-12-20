package org.onto.tests;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T4-1b onto-instances 服务 7 项（迁移自 graphdb/t2/test_t2_service.py，1:1）。
 * 连真实端点：onto-instances :7302 → Ontop :8080 / Fuseki :3030，审计落 onto.t_query_log。
 */
class OntoInstancesServiceTest {

    private static final String TOKEN_A = "jti-owner01-a1b2c3";   // role-A
    private static final String TOKEN_SYS = "jti-system01-test";  // role-system：A-14 未许可

    private static long auditCount(String userId) {
        String v = T.scalar("SELECT COUNT(*) FROM onto.t_query_log WHERE user_id='" + userId
                + "' AND event_type='result'");
        return Long.parseLong(v);
    }

    @Test
    void t2_1_health() {
        T.Res r = T.get(T.T2, "/health");
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals("onto-instances", r.str("service"));
        assertTrue(r.body().path("reachable").asBoolean(), "reachable 应为 true");
        assertTrue(r.body().path("queryRoles").toString().contains("role-A"), "queryRoles=" + r.body().path("queryRoles"));
        assertTrue(r.body().path("queryRoles").toString().contains("role-B"), "queryRoles=" + r.body().path("queryRoles"));
        assertTrue(r.body().path("queryRoles").toString().contains("role-C"), "queryRoles=" + r.body().path("queryRoles"));
        assertFalse(r.str("ontologyVersion") == null || r.str("ontologyVersion").isEmpty(), "本体版本为空");
    }

    @Test
    void t2_2_authorizedRoleReturnsRowsWithRegNo() {
        String expect = T.scalar("SELECT COUNT(*) FROM onto.t_project");
        String q = "SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }";
        T.Res r = T.post(T.T2, "/onto/instances",
                Map.of("sparql", q, "operatorId", "u-owner01", "tokenJti", TOKEN_A));
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals(26, r.str("regNo").length(), "regNo=" + r.str("regNo"));
        assertEquals(1, r.integer("rowCount"));
        assertEquals(expect, r.body().path("rows").path(0).path("c").asText(),
                "计数不符: " + r.raw());
        assertTrue(r.body().path("elapsedMs").isIntegralNumber(), "elapsedMs 应为整数");
    }

    @Test
    void t2_3_unauthorizedRole403AndAudited() {
        long before = auditCount("u-system01");
        T.Res r = T.post(T.T2, "/onto/instances",
                Map.of("sparql", "SELECT ?s WHERE { ?s a <http://example.org/pmg#Project> } LIMIT 1",
                        "operatorId", "u-system01", "tokenJti", TOKEN_SYS));
        long after = auditCount("u-system01");
        assertEquals(403, r.status(), "body=" + r.raw());
        assertEquals("no_permission", r.str("code"));
        assertEquals(before + 1, after, "审计跟踪行应 +1（拒绝也要留痕）");
    }

    @Test
    void t2_4_insertRejected400() {
        T.Res r = T.post(T.T2, "/onto/instances",
                Map.of("sparql", "INSERT DATA { <http://example.org/x> <http://example.org/y> \"1\" }",
                        "operatorId", "u-owner01", "tokenJti", TOKEN_A));
        assertEquals(400, r.status(), "body=" + r.raw());
        assertEquals("query_not_select", r.str("code"));
        assertFalse(r.str("regNo") == null || r.str("regNo").isEmpty(), "拒绝也应带 regNo");
    }

    @Test
    void t2_5_missingLimitAutoCapped() {
        T.Res r = T.post(T.T2, "/onto/instances",
                Map.of("sparql", "SELECT ?s ?p ?o WHERE { ?s ?p ?o }",
                        "operatorId", "u-owner01", "tokenJti", TOKEN_A));
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals(200, r.integer("rowCount"), "自动补上限后应为 200");
    }

    @Test
    void t2_6_servicePushdownUnsupported502() {
        String q = "SELECT ?s WHERE { SERVICE <http://127.0.0.1:3030/onto-def/sparql> { ?s ?p ?o } } LIMIT 1";
        T.Res r = T.post(T.T2, "/onto/instances",
                Map.of("sparql", q, "operatorId", "u-owner01", "tokenJti", TOKEN_A));
        assertEquals(502, r.status(), "body=" + r.raw());
        assertEquals("rewrite_unavailable", r.str("code"));
        String regNo = r.str("regNo");
        List<Map<String, Object>> rows = T.rows("SELECT event_type, decision, http_status FROM onto.t_query_log "
                + "WHERE request_id='" + regNo + "' ORDER BY seq");
        assertEquals(1, rows.size(), "审计跟踪应为单条 result 行: " + rows);
        assertEquals("result", rows.get(0).get("event_type"));
        assertEquals("deny", rows.get(0).get("decision"));
        assertEquals(502, ((Number) rows.get(0).get("http_status")).intValue());
    }

    @Test
    void t2_7_unreachableVkgReturns503() throws Exception {
        int port = 7393;
        String base = "http://127.0.0.1:" + port;
        Process p = null;
        if (!T.waitUp(base, 1)) {
            p = T.spawnJar("onto-instances.jar", Map.of(
                    "IQ_PORT", String.valueOf(port),
                    "IQ_VKG", "http://127.0.0.1:7297/repositories/pmg-vkg",
                    "IQ_TIMEOUT_MS", "2000"));
            assertTrue(T.waitUp(base, 20), "不可达实例未起来（端口 " + port + "）");
        }
        try {
            T.Res r = T.call(base, "/onto/instances",
                    Map.of("sparql", "SELECT ?s WHERE { ?s ?p ?o } LIMIT 1",
                            "operatorId", "u-owner01", "tokenJti", TOKEN_A), 60);
            assertEquals(503, r.status(), "body=" + r.raw());
            assertEquals("dependency_unavailable", r.str("code"));
        } finally {
            T.stop(p);
        }
    }
}
