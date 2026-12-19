package org.onto.action;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.onto.common.DbConfig;
import org.onto.common.SparqlHttpClient;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** T3-4a~f：action-control 规格加载/G1/G2/G3/卡片状态机。 */
class ActionControlTest {
    private static final ObjectMapper M = new ObjectMapper();
    private static ActionSpec spec;
    private static Gate gate;
    private static ShapeGate shapes;
    private static CardStore cards;
    private static final String TOKEN_A = "jti-fzr01-test";

    @BeforeAll
    static void setUp() {
        SparqlHttpClient def = new SparqlHttpClient(
                "http://127.0.0.1:3030/onto-def/sparql", SparqlHttpClient.EndpointKind.FUSEKI, 10000);
        SparqlHttpClient vkg = new SparqlHttpClient(
                "http://127.0.0.1:8080/sparql", SparqlHttpClient.EndpointKind.ONTOP, 15000);
        spec = new ActionSpec(def);
        gate = new Gate(def);
        shapes = new ShapeGate(def, vkg);
        cards = new CardStore(DbConfig.load());
    }

    @Test
    void specLoads13Actions() {
        assertEquals(13, spec.count());
        ActionSpec.Action a01 = spec.get("A-01");
        assertNotNull(a01);
        assertEquals("签约登记", a01.title);
        assertTrue(a01.permission.contains("role-A"));
        assertTrue(a01.guards.contains("shape-code-unique"));
    }

    @Test
    void catalogMatchesGolden() throws Exception {
        Path goldenPath = Path.of("docs", "migration", "baseline", "svc-t3-actions.json");
        if (!java.nio.file.Files.exists(goldenPath)) {
            goldenPath = Path.of("..", "..", "docs", "migration", "baseline", "svc-t3-actions.json");
        }
        JsonNode golden = M.readTree(java.nio.file.Files.readAllBytes(goldenPath));
        int goldenCount = golden.path("response").path("actions").size();
        assertEquals(13, goldenCount);
        List<Map<String, Object>> catalog = spec.catalog();
        assertEquals(goldenCount, catalog.size());
        Map<String, Object> a01 = catalog.stream()
                .filter(m -> "A-01".equals(m.get("actionId"))).findFirst().orElseThrow();
        assertEquals("签约登记", a01.get("title"));
        assertEquals("true", a01.get("hitlRequired"));
    }

    @Test
    void g1Authorize() {
        ActionSpec.Action a01 = spec.get("A-01");
        assertTrue(Gate.authorize(a01, List.of("role-A"), false).ok);
        Gate.AuthResult denied = Gate.authorize(a01, List.of("role-C"), false);
        assertFalse(denied.ok);
        assertEquals("no_permission", denied.code);
        // A-03 duty 需要授权码
        ActionSpec.Action a03 = spec.get("A-03");
        assertFalse(Gate.authorize(a03, List.of("role-A"), false).ok);
        assertTrue(Gate.authorize(a03, List.of("role-A"), true).ok);
    }

    @Test
    void g2ValidateMissingAndInvalid() {
        ActionSpec.Action a01 = spec.get("A-01");
        // 缺必填（projectName/stage + required_extra amount/date/voucherId）
        Gate.ValidateResult miss = gate.validate(a01, Collections.emptyMap(),
                Set.of("amount", "date", "voucherId"));
        assertFalse(miss.ok);
        assertTrue(miss.needInput);
        assertFalse(miss.missing.isEmpty());
        // 值非法：stage 枚举
        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("projectName", "测试项目");
        bad.put("stage", "not-a-stage");
        bad.put("amount", 1000);
        bad.put("date", "2026-01-01");
        bad.put("voucherId", "V-001");
        Gate.ValidateResult inv = gate.validate(a01, bad, Set.of("amount", "date", "voucherId"));
        assertFalse(inv.ok);
        assertEquals("param_invalid", inv.code);
    }

    @Test
    void cardStateMachineAndIdempotency() {
        String cardId = CardStore.newCardId();
        assertEquals(26, cardId.length());
        assertTrue(cardId.startsWith("C"));
        assertTrue(cards.issue(UUID.randomUUID().toString().replace("-", ""), cardId,
                "u-owner01", "A-01", null, Map.of("params", Map.of("projectName", "测试"))));
        assertEquals("open", cards.cardState(cardId));
        // 重复出卡应 1062 幂等失败
        assertFalse(cards.issue(UUID.randomUUID().toString().replace("-", ""), cardId,
                "u-owner01", "A-01", null, Map.of("params", Map.of())));
        // 消费
        assertTrue(cards.consume(UUID.randomUUID().toString().replace("-", ""), cardId,
                "u-owner01", "A-01", null, "card_consumed", "pass", Map.of()));
        assertEquals("consumed", cards.cardState(cardId));
        // 重复消费 1062
        assertFalse(cards.consume(UUID.randomUUID().toString().replace("-", ""), cardId,
                "u-owner01", "A-01", null, "card_consumed", "pass", Map.of()));
    }

    @Test
    void g3ShapeCheck() {
        ActionSpec.Action a01 = spec.get("A-01");
        // 用一个不存在的 projectId，形状判据应返回 checked 且不崩
        ShapeGate.Result r = shapes.precondition(a01, "999999999");
        assertNotNull(r);
        assertNotNull(r.checked);
    }
}
