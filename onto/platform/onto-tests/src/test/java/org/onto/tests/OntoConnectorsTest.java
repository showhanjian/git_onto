package org.onto.tests;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T4-1d onto-connectors 17 项（迁移自 graphdb/t3/tests/test_ext_services.py，C01–C17，1:1）。
 * 四真实实例 7311–7314（contract/first/acceptance/final），共享 onto.t_ext_fact。
 * 用例按序执行（同一项目序号 9001 的状态机推进），@BeforeAll 清理 9001 上轮数据。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OntoConnectorsTest {
    private static final String C = "9001";

    @BeforeAll
    static void reset() {
        T.sql("DELETE FROM onto.t_ext_fact WHERE project_id = " + C);
    }

    private static T.Res call(String domain, String path, Object body, String idem, Object ifMatch) {
        String base = switch (domain) {
            case "contract" -> T.EXT_CONTRACT;
            case "first" -> T.EXT_FIRST;
            case "acceptance" -> T.EXT_ACCEPTANCE;
            case "final" -> T.EXT_FINAL;
            default -> throw new IllegalArgumentException(domain);
        };
        Map<String, String> h = new LinkedHashMap<>();
        if (idem != null) h.put("Idempotency-Key", idem);
        if (ifMatch != null) h.put("If-Match", String.valueOf(ifMatch));
        return T.postH(base, path, body == null ? Map.of() : body, h);
    }

    private static T.Res get(String domain, String path) {
        String base = switch (domain) {
            case "contract" -> T.EXT_CONTRACT;
            case "first" -> T.EXT_FIRST;
            case "acceptance" -> T.EXT_ACCEPTANCE;
            case "final" -> T.EXT_FINAL;
            default -> throw new IllegalArgumentException(domain);
        };
        return T.get(base, path);
    }

    private static Map<String, Object> body(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private static String auth(T.Res r, String k) {
        return r.body().path("authoritative").path(k).asText();
    }

    private static int ver(T.Res r) {
        return r.body().path("authoritative").path("version").asInt();
    }

    @Test
    @Order(1)
    void c01_registerExpect() {
        T.Res r = call("first", "/receipts/" + C + "/expect",
                body("amount", 30000, "date", "2026-12-14", "docNo", "INV-T1"), "k1", null);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals("expecting", auth(r, "state"));
        assertEquals("state-first-unpaid", auth(r, "ontoState"));
        assertEquals(1, ver(r));
    }

    @Test
    @Order(2)
    void c02_duplicateRegister409() {
        T.Res r = call("first", "/receipts/" + C + "/expect",
                body("amount", 30000, "date", "2026-12-14", "docNo", "INV-T1"), "k2", null);
        assertEquals(409, r.status(), "body=" + r.raw());
        assertEquals("state_conflict", r.str("code"));
    }

    @Test
    @Order(3)
    void c03_sameIdempotencyKeyReplayed() {
        T.Res r = call("first", "/receipts/" + C + "/expect",
                body("amount", 30000, "date", "2026-12-14", "docNo", "INV-T1"), "k1", null);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertTrue(r.body().path("echo").path("replayed").asBoolean(), "应标记 replayed=true");
        assertEquals(1, ver(r));
    }

    @Test
    @Order(4)
    void c04_amendAmount() {
        T.Res r = call("first", "/receipts/" + C + "/amend",
                body("amount", 31000, "date", "2026-12-15", "docNo", "INV-T2"), "k3", null);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals(31000.0, r.body().path("authoritative").path("amount").asDouble(), 0.001);
        assertEquals(2, ver(r));
    }

    @Test
    @Order(5)
    void c05_confirmMissingBankRef400() {
        T.Res r = call("first", "/receipts/" + C + "/confirm",
                body("amount", 31000, "date", "2026-12-16"), "k4", null);
        assertEquals(400, r.status(), "body=" + r.raw());
        assertEquals("param_invalid", r.str("code"));
    }

    @Test
    @Order(6)
    void c06_confirmReceived() {
        T.Res r = call("first", "/receipts/" + C + "/confirm",
                body("amount", 31000, "date", "2026-12-16", "bankRef", "BR-T1", "docNo", "INV-T2"), "k5", null);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals("received", auth(r, "state"));
        assertEquals("state-first-paid", auth(r, "ontoState"));
        assertEquals(3, ver(r));
    }

    @Test
    @Order(7)
    void c07_duplicateConfirm409() {
        T.Res r = call("first", "/receipts/" + C + "/confirm",
                body("amount", 31000, "date", "2026-12-16", "bankRef", "BR-T2"), "k6", null);
        assertEquals(409, r.status(), "body=" + r.raw());
        assertEquals("duplicate", r.str("code"));
    }

    @Test
    @Order(8)
    void c08_ifMatchStale409() {
        T.Res r = call("first", "/receipts/" + C + "/amend",
                body("amount", 32000, "date", "2026-12-17", "docNo", "INV-T3"), "k7", 1);
        assertEquals(409, r.status(), "body=" + r.raw());
        assertEquals("version_conflict", r.str("code"));
    }

    @Test
    @Order(9)
    void c09_contractDraft() {
        T.Res r = call("contract", "/contracts/" + C + "/draft",
                body("projectName", "接口测试项目", "amount", 100000, "date", "2026-12-14", "docNo", "HT-T1"), "s1", null);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals("state-sign-unsigned", auth(r, "ontoState"));
    }

    @Test
    @Order(10)
    void c10_contractConfirmAmountMismatch422() {
        T.Res r = call("contract", "/contracts/" + C + "/confirm",
                body("projectCode", "EXT-T-9001", "amount", 120000, "date", "2026-12-14", "docNo", "HT-T1"), "s2", null);
        assertEquals(422, r.status(), "body=" + r.raw());
        assertEquals("business_rejected", r.str("code"));
    }

    @Test
    @Order(11)
    void c11_contractConfirmEffective() {
        T.Res r = call("contract", "/contracts/" + C + "/confirm",
                body("projectCode", "EXT-T-9001", "amount", 100000, "date", "2026-12-14", "docNo", "HT-T1"), "s2", null);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals("state-sign-signed", auth(r, "ontoState"));
    }

    @Test
    @Order(12)
    void c12_domainIsolation() {
        call("contract", "/contracts/" + C + "/draft",
                body("projectName", "接口测试项目", "amount", 5000, "date", "2026-12-14", "docNo", "HT-T2"), "s3", null);
        T.Res rc = get("contract", "/facts/" + C);
        T.Res rf = get("first", "/facts/" + C);
        assertEquals(200, rc.status(), rc.raw());
        assertEquals(200, rf.status(), rf.raw());
        assertEquals("effective", auth(rc, "state"), "同 projectId 合同域应保持 effective");
        assertEquals("received", auth(rf, "state"), "同 projectId 首付域应保持 received");
    }

    @Test
    @Order(13)
    void c13_acceptanceFail422StaysPending() {
        call("acceptance", "/acceptances/" + C + "/create",
                body("amount", 90000, "date", "2026-12-14", "docNo", "ACC-T1"), "a1", null);
        T.Res r = call("acceptance", "/acceptances/" + C + "/confirm",
                body("conclusion", "fail", "date", "2026-12-15"), "a2", null);
        assertEquals(422, r.status(), "body=" + r.raw());
        T.Res f = get("acceptance", "/facts/" + C);
        assertEquals(200, f.status(), f.raw());
        assertEquals("pending", auth(f, "state"));
    }

    @Test
    @Order(14)
    void c14_acceptancePass() {
        T.Res r = call("acceptance", "/acceptances/" + C + "/confirm",
                body("conclusion", "pass", "date", "2026-12-15"), "a3", null);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals("state-accept-passed", auth(r, "ontoState"));
    }

    @Test
    @Order(15)
    void c15_finalPaymentReceived() {
        call("final", "/receipts/" + C + "/expect",
                body("amount", 70000, "date", "2026-12-14", "docNo", "INV2-T1"), "f1", null);
        T.Res r = call("final", "/receipts/" + C + "/confirm",
                body("amount", 70000, "date", "2026-12-15", "bankRef", "BR2-T1"), "f2", null);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals("state-final-paid", auth(r, "ontoState"));
    }

    @Test
    @Order(16)
    void c16_missingIdempotencyKey400() {
        T.Res r = call("first", "/receipts/" + C + "/amend", body("amount", 1), null, null);
        assertEquals(400, r.status(), "body=" + r.raw());
        assertEquals("param_invalid", r.str("code"));
    }

    @Test
    @Order(17)
    void c17_missingOrInvalidProject404() {
        assertEquals(404, get("final", "/facts/999999").status());
        assertEquals(404, get("first", "/facts/abc").status());
    }
}
