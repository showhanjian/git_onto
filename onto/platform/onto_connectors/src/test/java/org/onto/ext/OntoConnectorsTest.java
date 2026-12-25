package org.onto.ext;

import org.junit.jupiter.api.Test;
import org.onto.common.DbConfig;
import org.onto.common.TraceContext;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 统一留痕口径下 external.receipt 事件的写入、读取与幂等。 */
class OntoConnectorsTest {
    private final ExtStore store = new ExtStore(DbConfig.load());
    /** 每次运行使用独立三元组，避免历史事件干扰"最新回执"判定。 */
    private final TraceContext CTX = new TraceContext(
            "ext-unit-user", "ext-unit-session", "ext-unit-trace-" + java.util.UUID.randomUUID());

    @Test
    void fourDomainsReceiptsRoundTrip() {
        String[] domains = {"contract", "first", "acceptance", "final"};
        for (String d : domains) {
            store.write(CTX, d, 8L, "220385-25067", "effective", "state-sign-signed",
                    java.math.BigDecimal.valueOf(3768000.00), "2025-06-02", "HT-220385-25067",
                    null, null, 1, "SEED-" + d, "RCPT-SEED-" + d);
            Map<String, Object> row = store.fetch(CTX, d, "8");
            assertNotNull(row, "domain " + d + " 应可读回执");
            assertEquals("effective", row.get("state"));
            assertEquals("state-sign-signed", row.get("ontoState"));
            assertEquals("220385-25067", row.get("projectCode"));
            Map<String, Object> receipt = ExtStore.receipt(d, d, "8", row, true);
            assertEquals("applied", receipt.get("status"));
            Map<?, ?> auth = (Map<?, ?>) receipt.get("authoritative");
            assertEquals(3768000.0, (Double) auth.get("amount"), 0.01);
            assertEquals("HT-220385-25067", auth.get("docNo"));
        }
    }

    @Test
    void upsertIsIdempotentByKey() {
        String pid = "900001";
        store.write(CTX, "contract", Long.parseLong(pid), "TEST-IDEM", "draft",
                "state-sign-unsigned", java.math.BigDecimal.valueOf(100.00), "2026-01-01",
                "HT-TEST", null, null, 1, "IDEM-TEST-001", "RCPT-TEST-001");
        Map<String, Object> first = store.fetch(CTX, "contract", pid);
        assertNotNull(first);
        assertEquals("IDEM-TEST-001", first.get("idemKey"));
        assertEquals(1, ((Number) first.get("ver")).intValue());

        // 同 _idem 重复写入：过程内幂等命中，不追加新行、版本不变
        store.write(CTX, "contract", Long.parseLong(pid), "TEST-IDEM", "draft",
                "state-sign-unsigned", java.math.BigDecimal.valueOf(100.00), "2026-01-01",
                "HT-TEST", null, null, 2, "IDEM-TEST-001", "RCPT-TEST-002");
        Map<String, Object> second = store.fetch(CTX, "contract", pid);
        assertEquals("IDEM-TEST-001", second.get("idemKey"));
        assertEquals(1, ((Number) second.get("ver")).intValue());

        // 新 _idem 表示新一次回执，追加为最新态
        store.write(CTX, "contract", Long.parseLong(pid), "TEST-IDEM", "draft",
                "state-sign-unsigned", java.math.BigDecimal.valueOf(100.00), "2026-01-01",
                "HT-TEST", null, null, 2, "IDEM-TEST-002", "RCPT-TEST-002");
        Map<String, Object> third = store.fetch(CTX, "contract", pid);
        assertEquals(2, ((Number) third.get("ver")).intValue());
        assertEquals("RCPT-TEST-002", third.get("receiptNo"));
    }
}
