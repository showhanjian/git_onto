package org.onto.ext;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.onto.common.DbConfig;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** T3-5a/b：onto-connectors 权威回执字段与金标准、upsert 幂等。 */
class OntoConnectorsTest {
    private static final ObjectMapper M = new ObjectMapper();
    private final ExtStore store = new ExtStore(DbConfig.load());

    private Path golden(String name) {
        Path p = Path.of("docs", "migration", "baseline", name);
        if (!Files.exists(p)) p = Path.of("..", "..", "docs", "migration", "baseline", name);
        return p;
    }

    @Test
    void fetchSeedContractMatchesGolden() throws Exception {
        Map<String, Object> row = store.fetch("contract", "8");
        assertNotNull(row);
        Map<String, Object> receipt = ExtStore.receipt("contract", "contract", "8", row, true);
        JsonNode golden = M.readTree(Files.readAllBytes(golden("svc-ext-7311.json")));
        JsonNode gr = golden.path("response");
        assertEquals("applied", receipt.get("status"));
        assertEquals(gr.path("receiptId").asText(), receipt.get("receiptId"));
        Map<?, ?> auth = (Map<?, ?>) receipt.get("authoritative");
        assertEquals("contract", auth.get("system"));
        assertEquals("contract", auth.get("domain"));
        assertEquals(8L, ((Number) auth.get("projectId")).longValue());
        assertEquals("220385-25067", auth.get("projectCode"));
        assertEquals("effective", auth.get("state"));
        assertEquals("state-sign-signed", auth.get("ontoState"));
        assertEquals(3768000.0, (Double) auth.get("amount"), 0.01);
        assertEquals("2025-06-02", auth.get("date"));
        assertEquals("HT-220385-25067", auth.get("docNo"));
    }

    @Test
    void allFourDomainsSeeded() {
        for (String d : new String[]{"contract", "first", "acceptance", "final"}) {
            assertNotNull(store.fetch(d, "8"), "domain " + d + " 应有种子");
        }
    }

    @Test
    void upsertIsIdempotentByKey() {
        // 用测试专用 project_id（900001），以 idem_key 幂等
        String pid = "900001";
        store.upsert("contract", Long.parseLong(pid), "TEST-IDEM", "draft",
                "state-sign-unsigned", 100.0, "2026-01-01", "HT-TEST", null, null,
                1, "IDEM-TEST-001", "RCPT-TEST-001");
        Map<String, Object> first = store.fetch("contract", pid);
        assertNotNull(first);
        assertEquals("IDEM-TEST-001", first.get("idemKey"));
        // 同主键 REPLACE 再写，幂等键不变
        store.upsert("contract", Long.parseLong(pid), "TEST-IDEM", "draft",
                "state-sign-unsigned", 100.0, "2026-01-01", "HT-TEST", null, null,
                2, "IDEM-TEST-001", "RCPT-TEST-002");
        Map<String, Object> second = store.fetch("contract", pid);
        assertEquals("IDEM-TEST-001", second.get("idemKey"));
        assertEquals(2, second.get("version"));
        // 清理测试数据
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(
                DbConfig.load().govJdbcUrl(), "onto_app", DbConfig.load().require("ONTO_APP_PASSWORD"));
             java.sql.PreparedStatement ps = c.prepareStatement(
                     "DELETE FROM onto.t_ext_fact WHERE domain='contract' AND project_id=900001")) {
            ps.executeUpdate();
        } catch (Exception e) {
            // 清理失败不影响断言
        }
    }
}
