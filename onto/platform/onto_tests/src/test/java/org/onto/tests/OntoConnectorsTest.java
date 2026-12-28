package org.onto.tests;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T4-1d onto_connectors 21 项（迁移自 graphdb/t3/tests/test_ext_services.py，C01–C17，1:1；
 * C18–C21 为完成动作续跑基线：无外部登记回执的迁移 / 历史项目按业务库现状放行或拒绝）。
 * 四域（contract/first/acceptance/final）统一经单端口 :7311/{domain}/ 访问，回执记入 t_audit_log。
 * 用例按序执行（同一项目序号 9001 的状态机推进），以独立会话三元组隔离每轮运行。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OntoConnectorsTest {
    private static final String C = "9001";
    private static final String SESSION = "ext-c-" + java.util.UUID.randomUUID().toString().replace("-", "");

    @BeforeAll
    static void reset() {
        // t_audit_log 只追加：以独立会话隔离，无需删除历史事件
        // 回写改造后外部服务会把业务事实写回业务库 pmg：为合成项目 9001 准备业务库基线（t_project 行），
        // 并清理历史运行留下的事件/凭证，保证状态机推进与用例可重复执行。
        cleanBiz();
        T.bsql("INSERT INTO t_project (id, project_name) VALUES (9001, '接口测试项目')");
    }

    @AfterAll
    static void tearDown() {
        cleanBiz();
    }

    private static void cleanBiz() {
        for (int id : new int[]{9001, 9002, 9003, 9004, 9005}) {
            T.bsql("DELETE FROM t_voucher WHERE project_id=" + id);
            T.bsql("DELETE FROM t_event WHERE project_id=" + id);
        }
        T.bsql("DELETE FROM t_project WHERE id BETWEEN 9001 AND 9005");
        // 合成项目使用显式 id，会顶高 AUTO_INCREMENT：清理后复位到 max(id)+1
        T.bsql("ALTER TABLE t_project AUTO_INCREMENT = 1");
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
        h.put("X-Onto-Session-Id", SESSION);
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
        return T.call(base, path, null, Map.of("X-Onto-Session-Id", SESSION), 30);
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

    @Test
    @Order(18)
    void c18_legacyContractConfirmSeededFromBiz() {
        // 迁移 / 历史项目：业务库已有签约登记（unsigned），但本会话无 draft 回执
        T.bsql("INSERT INTO t_project (id, project_code, project_name, sign_state, sign_amount, sign_date) "
                + "VALUES (9002, 'LEGACY-9002', '迁移项目9002', 'state-sign-unsigned', 50000, '2026-12-01')");
        T.Res r = call("contract", "/contracts/9002/confirm",
                body("amount", 50000, "date", "2026-12-02", "docNo", "HT-LEG-9002"), "l1", null);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals("effective", auth(r, "state"));
        assertEquals("state-sign-signed", auth(r, "ontoState"));
        assertEquals("LEGACY-9002", auth(r, "projectCode"), "缺省 projectCode 应取业务库既有编码");
        assertEquals(1, ver(r), "补种基线 version=0 → 本次完成写 version=1");

        assertEquals("state-sign-signed",
                T.bscalar("SELECT IFNULL(sign_state,'') FROM t_project WHERE id=9002"));
        assertEquals("1", T.bscalar("SELECT COUNT(*) FROM t_event WHERE project_id=9002 "
                + "AND event_type='evt-sign' AND action_type='act-complete'"));
        assertEquals("HT-LEG-9002", T.bscalar("SELECT voucher_no FROM t_voucher WHERE project_id=9002 "
                + "AND voucher_type='vtype-contract'"));
        assertEquals("LEGACY-9002-E001", T.bscalar("SELECT event_no FROM t_voucher WHERE project_id=9002 "
                + "AND voucher_no='HT-LEG-9002'"), "凭证应挂在本次完成事件上");

        T.Res again = call("contract", "/contracts/9002/confirm",
                body("amount", 50000, "date", "2026-12-02", "docNo", "HT-LEG-9002"), "l2", null);
        assertEquals(409, again.status(), "body=" + again.raw());
        assertEquals("duplicate", again.str("code"));
    }

    @Test
    @Order(19)
    void c19_legacyFirstConfirmSeededFromBiz() {
        T.bsql("INSERT INTO t_project (id, project_code, project_name, sign_state, first_state, "
                + "first_amount, first_date) VALUES (9003, 'LEGACY-9003', '迁移项目9003', "
                + "'state-sign-signed', 'state-first-unpaid', 3000, '2026-12-03')");
        T.Res r = call("first", "/receipts/9003/confirm",
                body("amount", 3000, "date", "2026-12-04", "bankRef", "BR-LEG-9003", "docNo", "FP-LEG-9003"),
                "l3", null);
        assertEquals(200, r.status(), "body=" + r.raw());
        assertEquals("received", auth(r, "state"));
        assertEquals("state-first-paid", auth(r, "ontoState"));
        assertEquals(1, ver(r));
        assertEquals("state-first-paid",
                T.bscalar("SELECT IFNULL(first_state,'') FROM t_project WHERE id=9003"));
        assertEquals("FP-LEG-9003", T.bscalar("SELECT voucher_no FROM t_voucher WHERE project_id=9003 "
                + "AND voucher_type='vtype-first-invoice' AND belongs_stage='stage-first'"));
    }

    @Test
    @Order(20)
    void c20_legacyConfirmIneligibleState409() {
        // 业务库已是签约完成态：无登记回执也不能重复完成
        T.bsql("INSERT INTO t_project (id, project_code, project_name, sign_state, sign_amount, sign_date) "
                + "VALUES (9004, 'LEGACY-9004', '迁移项目9004', 'state-sign-signed', 80000, '2026-12-05')");
        T.Res r = call("contract", "/contracts/9004/confirm",
                body("amount", 80000, "date", "2026-12-05", "docNo", "HT-LEG-9004"), "l4", null);
        assertEquals(409, r.status(), "body=" + r.raw());
        assertEquals("state_conflict", r.str("code"));
        assertEquals("state-sign-signed",
                T.bscalar("SELECT IFNULL(sign_state,'') FROM t_project WHERE id=9004"));
        assertEquals("0", T.bscalar("SELECT COUNT(*) FROM t_event WHERE project_id=9004"));
    }

    @Test
    @Order(21)
    void c21_legacyConfirmMissingProject409() {
        T.Res r = call("contract", "/contracts/9005/confirm",
                body("amount", 1000, "date", "2026-12-06", "docNo", "HT-LEG-9005"), "l5", null);
        assertEquals(409, r.status(), "body=" + r.raw());
        assertEquals("state_conflict", r.str("code"));
    }
}
