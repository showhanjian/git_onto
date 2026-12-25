package org.onto.action;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.onto.common.DbConfig;
import org.onto.common.SparqlHttpClient;
import org.onto.common.TraceContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** T3-4a~f：onto_actions 规格加载/G1/G2/G3/卡片状态机（Spec/Gate/CardStore 新口径）。 */
class OntoActionsTest {
    private static final ObjectMapper M = new ObjectMapper();
    private static SparqlHttpClient def;
    private static SparqlHttpClient vkg;
    private static Spec spec;
    private static CardStore cards;
    private static final Map<String, List<String>> EXTRA = Map.of(
            "register", List.of("amount", "date"),
            "sign-register", List.of("amount", "date"),
            "A-04", List.of("projectCode"));

    @BeforeAll
    static void setUp() {
        def = new SparqlHttpClient("http://127.0.0.1:3030/onto_def/sparql",
                SparqlHttpClient.EndpointKind.FUSEKI, 10000);
        vkg = new SparqlHttpClient("http://127.0.0.1:8080/sparql",
                SparqlHttpClient.EndpointKind.ONTOP, 15000);
        spec = Spec.load(def, vkg);
        cards = new CardStore(DbConfig.load());
    }

    @Test
    void specLoads13Actions() {
        assertEquals(13, spec.actionIds().size());
        Spec.Action a01 = spec.actions.get("A-01");
        assertNotNull(a01);
        assertEquals("签约登记", a01.label);
        assertTrue(a01.permission.contains("role-A"));
        assertTrue(a01.guards.contains("shape-code-unique"));
        assertEquals("true", a01.hitlRequired);
        assertEquals("params-sign-register", a01.params);
        // 39 格真值表：13 ALLOW
        Map<String, String[]> table = spec.decisionTable();
        long allow = table.values().stream().filter(v -> "ALLOW".equals(v[0])).count();
        assertEquals(13, allow);
    }

    @Test
    void catalogMatchesGolden() throws Exception {
        Path goldenPath = Path.of("docs", "migration", "baseline", "svc-t3-actions.json");
        if (!Files.exists(goldenPath)) {
            goldenPath = Path.of("..", "..", "docs", "migration", "baseline", "svc-t3-actions.json");
        }
        JsonNode golden = M.readTree(Files.readAllBytes(goldenPath));
        int goldenCount = golden.path("response").path("actions").size();
        assertEquals(13, goldenCount);
        List<Map<String, Object>> catalog = spec.catalog();
        assertEquals(goldenCount, catalog.size());
        Map<String, Object> a01 = catalog.stream()
                .filter(m -> "A-01".equals(m.get("actionId"))).findFirst().orElseThrow();
        assertEquals("签约登记", a01.get("title"));
        assertEquals("true", a01.get("hitlRequired"));
        assertEquals("sign-register", a01.get("params"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = (List<Map<String, Object>>) a01.get("fields");
        assertFalse(fields.isEmpty());
        assertTrue(fields.get(0).containsKey("enum"));
        Map<String, Object> a05 = catalog.stream()
                .filter(m -> "A-05".equals(m.get("actionId"))).findFirst().orElseThrow();
        assertEquals("首付登记", a05.get("title"));
        assertEquals("register", a05.get("params"));
        assertEquals(List.of("role-C"), a05.get("permission"));
    }

    @Test
    void g1Authorize() {
        assertTrue(Gate.authorize(spec, "A-01", List.of("role-A"), null).ok);
        Gate.Result denied = Gate.authorize(spec, "A-01", List.of("role-C"), null);
        assertFalse(denied.ok);
        assertEquals("no_permission", denied.code);
        assertEquals(403, denied.http);
        // prohibition 优先
        Gate.Result proh = Gate.authorize(spec, "A-02", List.of("role-B"), null);
        assertEquals("prohibition", proh.code);
        // A-03 duty 需要一次性授权码
        assertEquals("duty_unmet", Gate.authorize(spec, "A-03", List.of("role-A"), null).code);
        assertTrue(Gate.authorize(spec, "A-03", List.of("role-A"), true).ok);
        // 未声明动作
        assertEquals("unknown_action", Gate.authorize(spec, "A-77", List.of("role-A"), null).code);
    }

    @Test
    void g2ValidateMissingAndInvalid() {
        Gate.Result miss = Gate.validate(spec, "A-01", Collections.emptyMap(), EXTRA);
        assertFalse(miss.ok);
        assertTrue(miss.needInput);
        assertEquals("param_missing", miss.code);
        Set<String> fields = new HashSet<>();
        for (Map<String, Object> m : miss.missing) fields.add(String.valueOf(m.get("field")));
        // 签约登记族参数（18 形状版）不含 voucherId：凭证号仅属于完成族参数
        assertTrue(fields.containsAll(List.of("projectName", "stage", "amount", "date")));
        assertFalse(fields.contains("projectId"));
        assertFalse(fields.contains("voucherId"));

        Map<String, Object> good = new LinkedHashMap<>();
        good.put("projectName", "测试项目");
        good.put("stage", "sign");
        good.put("amount", "1234.56");
        good.put("date", "2026-06-01");
        Gate.Result ok = Gate.validate(spec, "A-01", good, EXTRA);
        assertTrue(ok.ok);
        assertEquals(1234.56, ((Number) ok.params.get("amount")).doubleValue(), 0.001);

        Map<String, Object> bad = new LinkedHashMap<>(good);
        bad.put("stage", "bogus");
        Gate.Result inv = Gate.validate(spec, "A-01", bad, EXTRA);
        assertFalse(inv.ok);
        assertEquals("param_invalid", inv.code);
        assertFalse(inv.invalid.isEmpty());
    }

    @Test
    void cardStateMachineAndIdempotency() {
        List<Map<String, Object>> missing = new ArrayList<>();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("field", "amount");
        m.put("desc", "金额");
        m.put("type", "decimal");
        m.put("enum", List.of());
        m.put("required", true);
        missing.add(m);
        String trace = UUID.randomUUID().toString().replace("-", "");
        TraceContext ctx = new TraceContext("u-owner01", "card-sm-" + trace, trace);
        CardStore.OpenCard oc = cards.cardOpen(ctx, trace, "u-owner01", "A-01", "", "fill",
                missing, Map.of("projectName", "测试"));
        String cardId = oc.cardId;
        assertEquals(26, cardId.length());
        assertTrue(cardId.startsWith("C"));
        assertEquals("open", cards.cardEventState(ctx, cardId));
        Map<String, Object> view = cards.cardView(ctx, cardId, spec);
        assertNotNull(view);
        assertEquals("need_input", view.get("status"));
        assertEquals("open", view.get("state"));
        assertEquals("签约登记", view.get("title"));
        // 消费一次成功
        assertTrue(cards.logTry(ctx, trace, cardId,
                "u-owner01", "A-01", "", "card_consumed", "pass", Map.of()));
        assertEquals("consumed", cards.cardEventState(ctx, cardId));
        // 重复消费幂等失败
        assertFalse(cards.logTry(ctx, trace, cardId,
                "u-owner01", "A-01", "", "card_consumed", "pass", Map.of()));
        assertEquals("consumed", cards.cardView(ctx, cardId, spec).get("state"));
    }

    @Test
    void g3ShapeCheck() {
        Gate.Result r = Gate.precondition(spec, "A-04", "8", Gate.askOf(vkg), false);
        assertNotNull(r);
        assertNotNull(r.checked);
        assertTrue(r.ok || "guard_unmet".equals(r.code));
        // NOT EXISTS 改写：无 NOT EXISTS 残留且含 OPTIONAL/!BOUND
        String sample = "SELECT $this WHERE { FILTER NOT EXISTS { $this pm:projectHasDocument ?d . "
                + "?d pm:voucherType pm:vtype-contract } }";
        String rw = Gate.rewriteNotExists(sample);
        assertFalse(rw.toUpperCase().contains("NOT EXISTS"));
        assertTrue(rw.contains("OPTIONAL") && rw.contains("!BOUND"));
    }
}
