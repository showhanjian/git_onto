package org.onto.tests;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.onto.action.CardStore;
import org.onto.action.Gate;
import org.onto.action.Spec;
import org.onto.common.SparqlHttpClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.*;
import java.util.concurrent.CyclicBarrier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * T4-1e onto_actions 112 项 JUnit 迁移（原型 L1–L5 观测口径 + 契约错误路径）。
 * L1 判据层 17 项（本体 ODRL 真值表，进程内）
 * L2 闸门层 32 项（G1 39 格 / G2 参数 / G3 形状 / NOT EXISTS 改写）
 * L3 日志层 10 项（事件约束 / 状态推导 / 并发 1062 / 轨迹还原）
 * L4 端到端 26 项（真实 :7303 + :7311/{domain} 外部桩 + MariaDB）
 * L5 宿主协同 19 项（目录 / 列表 / 单卡 / 取消 / 归属）
 * X  契约错误路径 8 项（bad_state/404/bad_json/unknown_route/too_large/503/unknown_action）
 * 合计 112 项；无逐字段比对 UUID/时间戳。
 */
class OntoActionsTest {
    private static final List<String> FAILS = new ArrayList<>();
    private static int TOTAL = 0;
    private static SparqlHttpClient def;
    private static SparqlHttpClient vkg;
    private static Spec spec;

    private static final List<String> ROLES = List.of("role-A", "role-B", "role-C");
    private static final List<String> KINETIC = new ArrayList<>();
    private static final Map<String, List<String>> EXTRA = new LinkedHashMap<>();

    @BeforeAll
    static void setUp() {
        for (int i = 1; i <= 13; i++) KINETIC.add(String.format("A-%02d", i));
        EXTRA.put("register", List.of("amount", "date"));
        EXTRA.put("sign-register", List.of("amount", "date"));
        EXTRA.put("A-04", List.of("projectCode"));
        def = new SparqlHttpClient("http://127.0.0.1:3030/onto_def/sparql",
                SparqlHttpClient.EndpointKind.FUSEKI, 15000);
        vkg = new SparqlHttpClient("http://127.0.0.1:7302/sparql",
                SparqlHttpClient.EndpointKind.ONTOP, 15000);
        spec = Spec.load(def, vkg);
    }

    // ================================================================ 断言基建

    private static void check(String name, boolean cond, Object detail) {
        TOTAL++;
        System.out.println((cond ? "  PASS  " : "  FAIL  ") + name + (cond ? "" : "   <- " + detail));
        if (!cond) FAILS.add(name + " <- " + detail);
    }

    private static void check(String name, boolean cond) {
        check(name, cond, "");
    }

    private static void assertLayerClean(int failStart) {
        assertEquals(failStart, FAILS.size(),
                "本层失败: " + FAILS.subList(failStart, FAILS.size()));
    }

    // ================================================================ 工具

    /** 本轮运行独占会话与交易流水三元组（t_audit_log 只追加，按三元组隔离历史运行）。 */
    private static final String SESSION = "act-" + UUID.randomUUID().toString().replace("-", "");
    private static final String TRACE = "act-" + UUID.randomUUID().toString().replace("-", "");
    private static final Map<String, String> HEADERS = Map.of(
            "X-Onto-Session-Id", SESSION, "X-Onto-Trace-Id", TRACE);

    private static T.Res call(String path, Object body) {
        return T.call(T.T3, path, body, HEADERS, 40);
    }

    private static T.Res get(String path) {
        return T.call(T.T3, path, null, HEADERS, 40);
    }

    private static Map<String, Object> op(String uid) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", uid);
        m.put("tokenJti", "jti-" + uid + "-test");
        return m;
    }

    private static Map<String, Object> body(Object... kv) {
        return T.map(kv);
    }

    private static List<String> textList(JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr != null && arr.isArray()) for (JsonNode n : arr) out.add(n.asText());
        return out;
    }

    private static boolean containsCard(T.Res lst, String cid) {
        for (JsonNode n : lst.body().path("cards")) {
            if (cid.equals(n.path("cardId").asText())) return true;
        }
        return false;
    }

    private static List<String> failureShapes(T.Res r) {
        List<String> out = new ArrayList<>();
        for (JsonNode f : r.body().path("failures")) out.add(f.path("shape").asText());
        return out;
    }

    private static List<String> skippedShapes(Gate.Result r) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> s : r.skipped) out.add(String.valueOf(s.get("shape")));
        return out;
    }

    /** 经统一写入口 sp_event_append 追加一条留痕；返回 biz_seq（0 表示 _idem 幂等命中）。 */
    private static long append(String user, String session, String trace, String type,
                               String payloadJson, String idem) throws SQLException {
        try (Connection c = T.rootConn();
             CallableStatement cs = c.prepareCall("CALL sp_event_append(?,?,?,?,?,?)")) {
            cs.setString(1, user);
            cs.setString(2, session);
            cs.setString(3, trace);
            cs.setString(4, type);
            cs.setString(5, payloadJson);
            if (idem == null) cs.setNull(6, Types.VARCHAR);
            else cs.setString(6, idem);
            try (ResultSet rs = cs.executeQuery()) {
                rs.next();
                return rs.getLong("biz_seq_");
            }
        }
    }

    private static String appendError(String user, String session, String trace, String type,
                                      String payloadJson, String idem) {
        try {
            append(user, session, trace, type, payloadJson, idem);
            return null;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    private static int insertErrno(String sql) {
        try (Connection c = T.rootConn(); Statement st = c.createStatement()) {
            st.executeUpdate(sql);
            return 0;
        } catch (SQLException e) {
            return e.getErrorCode();
        } catch (Exception e) {
            return -1;
        }
    }

    // ================================================================ L1 判据层 17 项

    @Test
    void l1Authz() {
        int fs = FAILS.size();
        Map<String, Spec.Action> acts = spec.actions;

        check("L1.A1 动作数=14", acts.size() == 14, acts.size());
        boolean hasAll = true;
        for (String k : KINETIC) if (!acts.containsKey(k)) hasAll = false;
        check("L1.A2 A-01..A-13 齐备", hasAll, acts.keySet());

        List<String> badPerm = new ArrayList<>(), badActor = new ArrayList<>();
        for (Map.Entry<String, Spec.Action> e : acts.entrySet()) {
            if ("A-14".equals(e.getKey())) continue;
            if (e.getValue().permission.size() != 1) badPerm.add(e.getKey());
            if (e.getValue().hitlActor.size() != 1) badActor.add(e.getKey());
        }
        check("L1.A3 除 A-14 外恒 1 个 permission", badPerm.isEmpty(), badPerm);
        check("L1.A4 除 A-14 外恒 1 个 hitl:actor", badActor.isEmpty(), badActor);

        int nProh = 0, nDuty = 0, nTrue = 0, nCond = 0, nFalse = 0;
        for (Spec.Action a : acts.values()) {
            nProh += a.prohibition.size();
            nDuty += a.duty.size();
            if ("true".equals(a.hitlRequired)) nTrue++;
            if ("conditional".equals(a.hitlRequired)) nCond++;
            if ("false".equals(a.hitlRequired)) nFalse++;
        }
        List<String> selfAll = new ArrayList<>(), selfKinetic = new ArrayList<>(), diff = new ArrayList<>();
        for (Map.Entry<String, Spec.Action> e : acts.entrySet()) {
            Spec.Action a = e.getValue();
            boolean same = !a.permission.isEmpty() && !a.hitlActor.isEmpty()
                    && a.permission.equals(a.hitlActor);
            if (same) {
                selfAll.add(e.getKey());
                if (KINETIC.contains(e.getKey())) selfKinetic.add(e.getKey());
            }
            if (!a.permission.isEmpty() && !a.hitlActor.isEmpty() && !a.permission.equals(a.hitlActor)) {
                diff.add(e.getKey());
            }
        }
        check("L1.B1 prohibition 共 6 条", nProh == 6, nProh);
        check("L1.B2 duty 共 1 条且为 A-03/role-B",
                acts.get("A-03").duty.equals(List.of("role-B:issueAuthCode")), acts.get("A-03").duty);
        check("L1.B3 required=true 共 10 条", nTrue == 10, nTrue);
        check("L1.B4 required=conditional 共 3 条", nCond == 3, nCond);
        List<String> condIds = new ArrayList<>();
        for (Map.Entry<String, Spec.Action> e : acts.entrySet()) {
            if ("conditional".equals(e.getValue().hitlRequired)) condIds.add(e.getKey());
        }
        Collections.sort(condIds);
        check("L1.B5 conditional 为 A-02/05/11", condIds.equals(List.of("A-02", "A-05", "A-11")), condIds);
        check("L1.B6 动力层内自审 7 处", selfKinetic.size() == 7, selfKinetic);
        check("L1.B7 全部动作自审 7 处", selfAll.size() == 7, selfAll);

        List<String> redundant = new ArrayList<>(), conflict = new ArrayList<>();
        for (String aid : KINETIC) {
            Spec.Action a = acts.get(aid);
            for (String role : ROLES) {
                boolean full = roleIn(role, a.permission) && !roleIn(role, a.prohibition);
                boolean permOnly = roleIn(role, a.permission);
                if (full == permOnly) {
                    if (roleIn(role, a.prohibition)) redundant.add(aid + "|" + role);
                } else {
                    conflict.add(aid + "|" + role);
                }
            }
        }
        check("L1.C1 6 条 prohibition 全部为冗余（无冲突）",
                redundant.size() == 6 && conflict.isEmpty(), "redundant=" + redundant.size() + " conflict=" + conflict);
        boolean equiv = true;
        for (String aid : KINETIC) {
            Spec.Action a = acts.get(aid);
            for (String role : ROLES) {
                boolean full = roleIn(role, a.permission) && !roleIn(role, a.prohibition);
                boolean permOnly = roleIn(role, a.permission);
                if (full != permOnly) equiv = false;
            }
        }
        check("L1.C2 当前数据下「仅 permission」与完整判定等价", equiv);

        Map<String, String[]> table = spec.decisionTable();
        int allow = 0, allowA = 0, allowC = 0, allowB = 0;
        for (String aid : KINETIC) {
            for (String role : ROLES) {
                String[] v = table.get(aid + "|" + role);
                boolean isAllow = v != null && "ALLOW".equals(v[0]);
                if (isAllow) {
                    allow++;
                    if ("role-A".equals(role)) allowA++;
                    if ("role-C".equals(role)) allowC++;
                    if ("role-B".equals(role)) allowB++;
                }
            }
        }
        check("L1.F1 期望 ALLOW 共 13 格（每动作恰 1 个执行角色）", allow == 13, allow);
        check("L1.F2 role-A 可执行 7 个", allowA == 7, allowA);
        check("L1.F3 role-C 可执行 6 个", allowC == 6, allowC);
        check("L1.F4 role-B 动力层执行权=0（仅审批，基线）", allowB == 0, allowB);

        assertLayerClean(fs);
    }

    private static boolean roleIn(String role, List<String> list) {
        return list != null && list.contains(role);
    }

    // ================================================================ L2 闸门层 32 项

    @Test
    void l2Gate() {
        int fs = FAILS.size();
        Map<String, String[]> table = spec.decisionTable();

        List<String> bad = new ArrayList<>();
        for (String aid : spec.actionIds()) {
            for (String role : ROLES) {
                String[] exp = table.get(aid + "|" + role);
                Gate.Result r = Gate.authorize(spec, aid, List.of(role), true);
                boolean okk = r.ok == "ALLOW".equals(exp[0]);
                if (!okk) bad.add(aid + "/" + role + " exp=" + exp[0] + " got=" + (r.ok ? "ALLOW" : r.code));
            }
        }
        check("L2.T1.1 39 格全部符合 permission∧¬prohibition", bad.isEmpty(), bad);
        long nAllow = table.values().stream().filter(v -> "ALLOW".equals(v[0])).count();
        check("L2.T1.2 期望 ALLOW=13 格", nAllow == 13, nAllow);

        check("L2.T2.1 role-B 执行 A-02 → prohibition",
                "prohibition".equals(Gate.authorize(spec, "A-02", List.of("role-B"), null).code));
        check("L2.T2.2 role-A 执行 A-07 → prohibition（出纳动作）",
                "prohibition".equals(Gate.authorize(spec, "A-07", List.of("role-A"), null).code));
        check("L2.T2.3 A-03 无授权码 → duty_unmet",
                "duty_unmet".equals(Gate.authorize(spec, "A-03", List.of("role-A"), null).code));
        check("L2.T2.4 A-03 持授权码 → ALLOW",
                Gate.authorize(spec, "A-03", List.of("role-A"), true).ok);

        Spec s2 = new Spec();
        Spec.Action a99 = new Spec.Action();
        a99.id = "A-99";
        a99.permission.add("role-A");
        a99.prohibition.add("role-A");
        s2.actions.put("A-99", a99);
        check("L2.T2.5 注入冲突（perm∧proh 同角色）→ prohibition 优先",
                "prohibition".equals(Gate.authorize(s2, "A-99", List.of("role-A"), null).code));
        check("L2.T2.6 未声明动作 → unknown_action",
                "unknown_action".equals(Gate.authorize(spec, "A-77", List.of("role-A"), null).code));

        // ---- G2 参数 ----
        Gate.Result r = Gate.validate(spec, "A-01", Collections.emptyMap(), EXTRA);
        Set<String> gotMissing = new HashSet<>();
        for (Map<String, Object> m : r.missing) gotMissing.add(String.valueOf(m.get("field")));
        check("L2.T3.1 A-01 空参 → param_missing", "param_missing".equals(r.code), r.code);
        check("L2.T3.2 A-01 缺 projectName/stage（不要求 projectId）",
                gotMissing.containsAll(List.of("projectName", "stage")) && !gotMissing.contains("projectId"),
                gotMissing);
        check("L2.T3.3 A-01 amount/date 因 requiredExtra 也必填（登记无 voucherId）",
                gotMissing.containsAll(List.of("amount", "date")) && !gotMissing.contains("voucherId"), gotMissing);
        check("L2.T3.4 缺字段返回 need_input=True", r.needInput);

        Map<String, Object> full = new LinkedHashMap<>();
        full.put("projectName", "测试项目");
        full.put("stage", "sign");
        full.put("amount", 1000);
        full.put("date", "2026-12-14");
        check("L2.T3.5 A-01 参数齐备 → pass",
                Gate.validate(spec, "A-01", full, EXTRA).ok);
        Map<String, Object> badStage = new LinkedHashMap<>(full);
        badStage.put("stage", "bogus");
        check("L2.T3.6 stage 非法 → param_invalid（不出卡）",
                "param_invalid".equals(Gate.validate(spec, "A-01", badStage, EXTRA).code));
        Map<String, Object> badAmt = new LinkedHashMap<>(full);
        badAmt.put("amount", "abc");
        check("L2.T3.7 amount 非数字 → param_invalid",
                "param_invalid".equals(Gate.validate(spec, "A-01", badAmt, EXTRA).code));
        Map<String, Object> strAmt = new LinkedHashMap<>(full);
        strAmt.put("amount", "1234.56");
        Gate.Result okAmt = Gate.validate(spec, "A-01", strAmt, EXTRA);
        check("L2.T3.8 amount 字符串数字 → 接受并转 float",
                okAmt.ok && Math.abs(((Number) okAmt.params.get("amount")).doubleValue() - 1234.56) < 1e-6,
                okAmt.params.get("amount"));
        Map<String, Object> fullName = new LinkedHashMap<>(full);
        fullName.put("stage", "stage-sign");
        check("L2.T3.9 stage 全名 stage-sign 也接受",
                Gate.validate(spec, "A-01", fullName, EXTRA).ok);

        Map<String, Object> a04 = new LinkedHashMap<>();
        a04.put("projectId", "x");
        a04.put("stage", "sign");
        a04.put("amount", 1);
        a04.put("date", "2026-01-01");
        Gate.Result a04r = Gate.validate(spec, "A-04", a04, Collections.emptyMap());
        boolean hasVoucher = false;
        for (Map<String, Object> m : a04r.missing) {
            if ("voucherId".equals(m.get("field"))) hasVoucher = true;
        }
        check("L2.T3.10 A-04 缺 voucherId → missing",
                "param_missing".equals(a04r.code) && hasVoucher, a04r.code + " " + a04r.missing);

        Map<String, Object> a04full = new LinkedHashMap<>(a04);
        a04full.put("voucherId", "v");
        a04full.put("approver", "someone");
        Gate.Result a04ok = Gate.validate(spec, "A-04", a04full, Collections.emptyMap());
        check("L2.T3.11 param-approver 已废弃：不校验且列入 ignored",
                a04ok.ok && a04ok.ignored.contains("approver"),
                "ok=" + a04ok.ok + " ignored=" + a04ok.ignored + " missing=" + a04ok.missing);
        Gate.Result a03r = Gate.validate(spec, "A-03", Map.of("projectId", "x"), Collections.emptyMap());
        boolean hasAuthCode = false;
        for (Map<String, Object> m : a03r.missing) {
            if ("authCode".equals(m.get("field"))) hasAuthCode = true;
        }
        check("L2.T3.12 A-03 缺 authCode → missing",
                "param_missing".equals(a03r.code) && hasAuthCode, a03r.code + " " + a03r.missing);

        // ---- G3 前置（真实项目） ----
        String cUnsigned = T.bscalar("SELECT id FROM t_project WHERE sign_state='state-sign-unsigned' LIMIT 1");
        String cAcceptAbsent = T.bscalar("SELECT id FROM t_project WHERE milestone='ms-first' "
                + "AND accept_state IS NULL AND first_state='state-first-paid' LIMIT 1");
        String cAcceptPending = T.bscalar("SELECT id FROM t_project WHERE milestone='ms-first' "
                + "AND accept_state='state-accept-pending' LIMIT 1");
        String cSigned = T.bscalar("SELECT id FROM t_project WHERE sign_state='state-sign-signed' LIMIT 1");
        String cMsAccept = T.bscalar("SELECT id FROM t_project WHERE milestone='ms-accept' LIMIT 1");
        Gate.Ask ask = Gate.askOf(vkg);

        Gate.Result r1 = Gate.precondition(spec, "A-04", cUnsigned, ask, false);
        check("L2.T4.1 A-04 未签约项目 → 前置通过", r1.ok, r1.code);
        boolean hasVoucherSkipped = false;
        for (String s : skippedShapes(r1)) if (s.contains("voucher")) hasVoucherSkipped = true;
        check("L2.T4.2 A-04 前置不再含凭证形状（凭证改为完成时挂载）", !hasVoucherSkipped, skippedShapes(r1));

        Gate.Result r3 = Gate.precondition(spec, "A-04", cSigned, ask, false);
        check("L2.T4.3 A-04 已签约项目 → guard_unmet（非未签约状态）",
                "guard_unmet".equals(r3.code), r3.code);
        List<String> why = new ArrayList<>();
        for (Map<String, Object> f : r3.failures) why.add(String.valueOf(f.get("shape")));
        check("L2.T4.4 失败项指向 shape-sign-unsigned", why.contains("shape-sign-unsigned"), why);

        check("L2.T4.5 A-08 里程碑首付+验收未建档 → 前置通过",
                Gate.precondition(spec, "A-08", cAcceptAbsent, ask, false).ok);
        Gate.Result r6 = Gate.precondition(spec, "A-08", cAcceptPending, ask, false);
        check("L2.T4.6 A-08 验收已建档 → guard_unmet（不能重复登记）",
                "guard_unmet".equals(r6.code), r6.code);
        check("L2.T4.7 A-09 验收中 → 前置通过",
                Gate.precondition(spec, "A-09", cAcceptPending, ask, false).ok);
        check("L2.T4.8 A-11 里程碑非尾款 → guard_unmet",
                "guard_unmet".equals(Gate.precondition(spec, "A-11", cMsAccept, ask, false).code));

        // ---- NOT EXISTS 改写（Ontop 实测） ----
        Gate.Result r5 = null;
        boolean threw = false;
        try {
            r5 = Gate.precondition(spec, "A-04", cUnsigned, ask, true);
        } catch (Exception e) {
            threw = true;
        }
        check("L2.T5.1 严格模式不抛 500（A-04 仅状态守卫，改写路径保留）",
                !threw && r5 != null && ("guard_unmet".equals(r5.code) || r5.ok),
                threw ? "exception" : (r5 == null ? "null" : r5.code));
        List<String> why5 = new ArrayList<>();
        if (r5 != null) for (Map<String, Object> f : r5.failures) why5.add(String.valueOf(f.get("shape")));
        check("L2.T5.2 A-04 失败项不含凭证形状（凭证不再作前置）",
                r5 != null && why5.stream().noneMatch(x -> x.contains("voucher")), why5);

        String sample = "SELECT $this WHERE { FILTER NOT EXISTS { $this pm:projectHasDocument ?d . "
                + "?d pm:voucherType pm:vtype-contract } }";
        String rw = Gate.rewriteNotExists(sample);
        check("L2.T5.3 改写输出不含 NOT EXISTS", !rw.toUpperCase().contains("NOT EXISTS"), rw);
        check("L2.T5.4 改写输出含 OPTIONAL + !BOUND", rw.contains("OPTIONAL") && rw.contains("!BOUND"), rw);

        assertLayerClean(fs);
    }

    // ================================================================ L3 日志层 10 项

    @Test
    void l3Log() throws Exception {
        int fs = FAILS.size();
        String U = "l3-user", S = "l3-session";
        String TR = "l3-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);

        // A1 参数拒绝事件可无 cardId（payload 仅带拒绝原因）
        long s1 = append(U, S, TR + "-t1", "action.gate_reject",
                "{\"stage\":\"param\",\"code\":\"param_invalid\"}", null);
        check("L3.A1 action.gate_reject 无 cardId 可追加", s1 == 1, s1);
        // A2 卡片签发事件带 cardId，业务序号连续
        long s2 = append(U, S, TR + "-t1", "action.card_issue",
                "{\"_idem\":\"C1\",\"cardId\":\"C1\",\"actor\":\"role-C\",\"actionId\":\"A-05\","
                        + "\"project\":\"1\",\"outcome\":\"pending\",\"missing\":[\"amount\"]}", "C1");
        check("L3.A2 action.card_issue 带 cardId 可追加（biz_seq 连续）", s2 == 2, s2);
        // A3 缺宿主三要素 → 过程 fail-closed 拒绝
        String e3 = appendError(U, "", TR + "-t2", "action.card_issue", "{}", null);
        check("L3.A3 缺少 session_id → TRACE_CONTEXT_REQUIRED 拒绝",
                e3 != null && (e3.contains("TRACE_CONTEXT_REQUIRED") || e3.contains("45000")), e3);
        // A4 非法 payload JSON → 过程拒绝（CHECK 补偿）
        String e4 = appendError(U, S, TR + "-t3", "action.card_issue", "not-json", null);
        check("L3.A4 非法 payload_json → CHECK_FAILED 拒绝",
                e4 != null && (e4.contains("CHECK_FAILED") || e4.contains("45000")), e4);

        // B1 有 issue 无 consumed → 卡片开着
        String q = "SELECT COUNT(*) FROM t_audit_log a WHERE a.user_id='" + U + "' AND a.session_id='" + S
                + "' AND a.trace_id='" + TR + "-t1' AND a.event_type='action.card_issue' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(a.payload_json,'$.cardId'))='C1' "
                + "AND NOT EXISTS (SELECT 1 FROM t_audit_log b WHERE b.user_id=a.user_id "
                + "AND b.session_id=a.session_id AND b.trace_id=a.trace_id "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(b.payload_json,'$.cardId'))='C1' "
                + "AND b.event_type IN ('action.card_consumed','action.card_cancelled'))";
        check("L3.B1 有 issue 无 consumed → 卡片开着", "1".equals(T.scalar(q)), T.scalar(q));
        long b2 = append(U, S, TR + "-t1", "action.card_consumed",
                "{\"_idem\":\"C1\",\"cardId\":\"C1\",\"outcome\":\"pass\",\"amount\":100}", "C1");
        check("L3.B2 首次消费成功", b2 == 3, b2);
        check("L3.B3 消费后卡片关闭", "0".equals(T.scalar(q)), T.scalar(q));

        // 并发双击：过程内锁末行串行化 + _idem 去重 → 每轮恰好 1 成功 + 1 幂等命中
        int roundsOk = 0;
        for (int i = 0; i < 5; i++) {
            String card = "C" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            String tr = TR + "-p" + i;
            append(U, S, tr, "action.card_issue",
                    "{\"_idem\":\"" + card + "\",\"cardId\":\"" + card + "\"}", card);
            final String cardF = card;
            final String trF = tr;
            CyclicBarrier barrier = new CyclicBarrier(2);
            List<Long> results = Collections.synchronizedList(new ArrayList<>());
            Thread[] ts = new Thread[2];
            for (int n = 1; n <= 2; n++) {
                final int worker = n;
                ts[n - 1] = new Thread(() -> {
                    try {
                        barrier.await();
                    } catch (Exception ignored) {
                    }
                    try {
                        results.add(append(U, S, trF, "action.card_consumed",
                                "{\"_idem\":\"" + cardF + "\",\"cardId\":\"" + cardF
                                        + "\",\"amount\":" + (100 + worker) + "}", cardF));
                    } catch (Exception e) {
                        results.add(-1L);
                    }
                });
                ts[n - 1].start();
            }
            for (Thread t : ts) t.join();
            int succ = 0, dedup = 0;
            for (long x : results) {
                if (x > 0) succ++;
                if (x == 0) dedup++;
            }
            if (results.size() == 2 && succ == 1 && dedup == 1) roundsOk++;
            else System.out.println("    第 " + (i + 1) + " 轮异常: " + results);
        }
        check("L3.C1 5 轮并发，每轮恰好 1 成功 1 幂等命中", roundsOk == 5, roundsOk + "/5");
        String c2 = T.scalar("SELECT COUNT(*) FROM t_audit_log WHERE user_id='" + U
                + "' AND session_id='" + S + "' AND trace_id LIKE '" + TR + "-p%' "
                + "AND event_type='action.card_consumed'");
        check("L3.C2 5 张卡共 5 条消费记录（无重复）", "5".equals(c2), c2);

        List<Map<String, Object>> rows = T.rows("SELECT event_type FROM t_audit_log WHERE user_id='" + U
                + "' AND session_id='" + S + "' AND trace_id='" + TR + "-t1' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.cardId'))='C1' ORDER BY biz_seq");
        List<String> evs = new ArrayList<>();
        for (Map<String, Object> row : rows) evs.add(String.valueOf(row.get("event_type")));
        check("L3.D1 C1 轨迹 = action.card_issue → action.card_consumed",
                evs.equals(List.of("action.card_issue", "action.card_consumed")), evs);

        assertLayerClean(fs);
    }

    // ================================================================ L4 端到端 26 项

    /**
     * 回写改造后 A-05 会真实推进业务库（t_project.first_state / t_event / t_voucher）。
     * 用例前把目标项目恢复为「已签约、首付未建档」：清掉本类用例在这些项目上留下的首付事件/票据行
     * （历史基线项目原本无 t_event/t_voucher），保证用例可重复执行。
     */
    private static void resetFirstFacts(int... ids) {
        for (int id : ids) {
            T.bsql("DELETE v FROM t_voucher v JOIN t_event e ON v.event_no=e.event_no AND v.project_id=e.project_id "
                    + "WHERE e.project_id=" + id + " AND e.event_type='evt-first'");
            T.bsql("DELETE FROM t_event WHERE project_id=" + id + " AND event_type='evt-first'");
            T.bsql("UPDATE t_project SET first_state=NULL, first_amount=NULL, first_date=NULL WHERE id=" + id);
        }
    }

    /** 用例结束后恢复三个目标项目的首付基线，避免测试回写污染业务库。 */
    @AfterAll
    static void cleanBizFacts() {
        try {
            resetFirstFacts(12, 13, 15);
        } catch (Exception ignored) {
        }
    }

    @Test
    void l4E2e() throws Exception {
        int fs = FAILS.size();
        // 本轮独占会话三元组：t_audit_log 只追加，历史运行与新运行天然隔离
        resetFirstFacts(12, 13, 15);

        // E1 A-05 首付登记（role-C 两轮：确认卡 → 回填）
        String P = "12";
        T.Res st1 = call("/onto/actions/A-05", body("operator", op("caiwu01"),
                "params", body("projectId", P, "stage", "first", "amount", 5000,
                        "date", "2026-12-14", "voucherId", "INV-E1-001")));
        check("L4.E1.1 首发返回确认卡", st1.status() == 200 && "need_input".equals(st1.str("status")),
                st1.status() + " " + st1.raw());
        String cid = st1.str("cardId");
        T.Res r2 = call("/onto/actions/A-05/card", body("operator", op("caiwu01"),
                "cardId", cid, "fields", body("_confirm", true)));
        check("L4.E1.2 回填后 applied", "applied".equals(r2.str("status")), r2.raw());
        String onto = r2.body().path("receipt").path("authoritative").path("ontoState").asText();
        check("L4.E1.3 回执 ontoState=state-first-unpaid", "state-first-unpaid".equals(onto), onto);
        String idem = r2.body().path("receipt").path("echo").path("idempotencyKey").asText();
        check("L4.E1.4 幂等键取自本体模板", (P + ":first").equals(idem), idem);

        // E2 卡片一次性
        T.Res r3 = call("/onto/actions/A-05/card", body("operator", op("caiwu01"),
                "cardId", cid, "fields", body("_confirm", true)));
        check("L4.E2.1 同卡重放 → 409 card_consumed",
                r3.status() == 409 && "card_consumed".equals(r3.str("code")),
                r3.status() + " " + r3.raw());

        // E3 缺字段出 fill 卡
        String P3 = "13";
        T.Res e3r1 = call("/onto/actions/A-05", body("operator", op("caiwu02"),
                "params", body("projectId", P3, "stage", "first")));
        check("L4.E3.1 缺 amount/date → need_input fill",
                "need_input".equals(e3r1.str("status")) && "fill".equals(e3r1.str("mode")), e3r1.raw());
        Set<String> miss = new HashSet<>();
        for (JsonNode m : e3r1.body().path("missing")) miss.add(m.path("field").asText());
        check("L4.E3.2 缺失清单仅含 amount/date（登记无 voucherId）",
                miss.containsAll(List.of("amount", "date")) && !miss.contains("voucherId"), miss);
        check("L4.E3.3 卡片带字段规格（供渲染）",
                e3r1.body().path("fields").size() >= 4, e3r1.body().path("fields").size());
        T.Res e3r2 = call("/onto/actions/A-05/card", body("operator", op("caiwu02"),
                "cardId", e3r1.str("cardId"),
                "fields", body("amount", 8000, "date", "2026-12-15", "voucherId", "INV-E3-001")));
        check("L4.E3.4 补齐后 applied", "applied".equals(e3r2.str("status")), e3r2.raw());

        // E4 授权拒绝
        T.Res e4r = call("/onto/actions/A-02", body("operator", op("guanli01"),
                "params", body("requestId", "q1", "projectId", P, "stage", "sign", "changes", "amount=1")));
        check("L4.E4.1 role-B 执行 A-02 → 403 prohibition",
                e4r.status() == 403 && "prohibition".equals(e4r.str("code")),
                e4r.status() + " " + e4r.str("code"));
        T.Res e4r2 = call("/onto/actions/A-07", body("operator", op("fzr01"),
                "params", body("projectId", P, "stage", "first", "amount", 1, "date", "2026-12-14",
                        "voucherId", "x")));
        check("L4.E4.2 role-A 执行 A-07 → 403 prohibition",
                e4r2.status() == 403 && "prohibition".equals(e4r2.str("code")),
                e4r2.status() + " " + e4r2.raw());
        int rej = 0;
        for (Map<String, Object> row : T.rows("SELECT COUNT(*) c FROM t_audit_log WHERE user_id='"
                + T.TRACE_USER + "' AND session_id='" + SESSION + "' AND trace_id='" + TRACE
                + "' AND event_type='action.gate_reject' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.actionId'))='A-02'")) {
            rej = Integer.parseInt(String.valueOf(row.get("c")));
        }
        check("L4.E4.3 拒绝已留痕", rej >= 1, rej);

        // E5 A-03 duty（两人控制）
        String p3 = T.bscalar("SELECT id FROM t_project WHERE sign_state='state-sign-unsigned' LIMIT 1");
        T.Res e5r1 = call("/onto/actions/A-03", body("operator", op("fzr01"),
                "params", body("projectId", p3, "authCode", "NOT-ISSUED")));
        check("L4.E5.1 无有效授权码 → 403 duty_unmet",
                e5r1.status() == 403 && "duty_unmet".equals(e5r1.str("code")),
                e5r1.status() + " " + e5r1.raw());
        // 本轮会话独立，无历史授权码使用记录，无需清理
        T.Res e5r2 = call("/onto/actions/authcodes", body("operator", op("guanli01"),
                "projectCode", p3, "code", "AC-E5-TEST"));
        check("L4.E5.2 role-B 签发授权码",
                e5r2.status() == 200 && "issued".equals(e5r2.str("status")), e5r2.raw());
        T.Res e5r3 = call("/onto/actions/authcodes", body("operator", op("fzr01"),
                "projectCode", p3, "code", "AC-X"));
        check("L4.E5.3 role-A 签发授权码 → 403", e5r3.status() == 403, e5r3.status() + " " + e5r3.raw());
        T.Res e5r4 = call("/onto/actions/A-03", body("operator", op("fzr01"),
                "params", body("projectId", p3, "authCode", "AC-E5-TEST")));
        check("L4.E5.4 持有效授权码 → 进入确认卡", "need_input".equals(e5r4.str("status")), e5r4.raw());

        // E6 前置闸门（已签约项目不能再做签约完成）
        String P6 = "8";
        T.Res e6r1 = call("/onto/actions/A-04", body("operator", op("fzr02"),
                "params", body("projectId", P6, "stage", "sign", "amount", 1000, "date", "2026-12-14",
                        "voucherId", "HT-E6-001", "projectCode", "220385-25067")));
        T.Res e6r2;
        if ("need_input".equals(e6r1.str("status"))) {
            e6r2 = call("/onto/actions/A-04/card", body("operator", op("fzr02"),
                    "cardId", e6r1.str("cardId"), "fields", body("_confirm", true)));
        } else {
            e6r2 = e6r1;
        }
        check("L4.E6.1 已签约 → 409 guard_unmet",
                "rejected".equals(e6r2.str("status")) && "guard_unmet".equals(e6r2.str("code")),
                e6r2.raw());
        check("L4.E6.2 失败项指向 shape-sign-unsigned",
                failureShapes(e6r2).contains("shape-sign-unsigned"), failureShapes(e6r2));

        // E7 参数非法（不出卡）
        T.Res e7 = call("/onto/actions/A-05", body("operator", op("caiwu01"),
                "params", body("projectId", P, "stage", "bogus", "amount", 1, "date", "2026-12-14",
                        "voucherId", "x")));
        check("L4.E7.1 stage 非法 → 400 param_invalid（无 cardId）",
                e7.status() == 400 && "param_invalid".equals(e7.str("code")) && !e7.has("cardId"),
                e7.status() + " " + e7.raw());

        // E8 并发双击同一张卡
        String P8 = "15";
        T.Res e8r1 = call("/onto/actions/A-05", body("operator", op("caiwu03"),
                "params", body("projectId", P8, "stage", "first", "amount", 3000, "date", "2026-12-14",
                        "voucherId", "INV-E8-001")));
        String cid8 = e8r1.str("cardId");
        final String cid8f = cid8 == null ? "" : cid8;
        check("L4.E8.1 拿到确认卡", cid8 != null && !cid8.isEmpty(), e8r1.raw());
        CyclicBarrier barrier = new CyclicBarrier(2);
        List<T.Res> out = Collections.synchronizedList(new ArrayList<>());
        Thread[] ts = new Thread[2];
        for (int n = 0; n < 2; n++) {
            ts[n] = new Thread(() -> {
                try {
                    barrier.await();
                } catch (Exception ignored) {
                }
                out.add(call("/onto/actions/A-05/card", body("operator", op("caiwu03"),
                        "cardId", cid8f, "fields", body("_confirm", true))));
            });
            ts[n].start();
        }
        for (Thread t : ts) t.join();
        int cons = 0, other = 0;
        for (T.Res x : out) {
            if ("card_consumed".equals(x.str("code"))) cons++;
            else other++;
        }
        check("L4.E8.2 恰好一个被挡为 card_consumed", cons == 1, "out=" + out.size() + " cons=" + cons);
        check("L4.E8.3 另一个进入业务处理", other == 1, "out=" + out.size() + " other=" + other);

        // E9 卡片过期（惰性判定）：直接追加一张 expires_at 已过期的 card_issue 事件
        String cid9 = "C" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        Map<String, Object> expired = new LinkedHashMap<>();
        expired.put("_idem", cid9);
        expired.put("cardId", cid9);
        expired.put("actor", "caiwu04");
        expired.put("actionId", "A-05");
        expired.put("project", P3);
        expired.put("outcome", "pending");
        expired.put("mode", "confirm");
        expired.put("missing", new ArrayList<>());
        expired.put("present", new ArrayList<>());
        expired.put("present_map", new LinkedHashMap<>());
        expired.put("expires_at", "2026-01-01 00:00:00");
        try {
            append(T.TRACE_USER, SESSION, TRACE, "action.card_issue",
                    T.M.writeValueAsString(expired), cid9);
            T.Res e9 = call("/onto/actions/A-05/card", body("operator", op("caiwu04"),
                    "cardId", cid9, "fields", body("_confirm", true)));
            check("L4.E9.1 过期卡 → 409 card_expired",
                    e9.status() == 409 && "card_expired".equals(e9.str("code")),
                    e9.status() + " " + e9.raw());
        } catch (Exception ex) {
            check("L4.E9.1 过期卡 → 409 card_expired", false, "构造过期事件失败 " + ex);
        }

        // E10 卡片归属校验
        T.Res e10 = call("/onto/actions/A-05/card", body("operator", op("caiwu99"),
                "cardId", cid9 == null ? "C0" : cid9, "fields", body("_confirm", true)));
        check("L4.E10.1 他人卡片 → 409 card_mismatch",
                e10.status() == 409 && "card_mismatch".equals(e10.str("code")),
                e10.status() + " " + e10.raw());

        // E11 日志可追溯
        Map<String, Object> nobodyOp = new LinkedHashMap<>();
        nobodyOp.put("id", "nobody");
        T.Res e11 = call("/onto/actions/A-05", body("operator", nobodyOp,
                "params", body("projectId", P, "stage", "first")));
        check("L4.E11.1 无令牌 → 401 unauthorized（身份只由令牌解析）",
                e11.status() == 401 && "unauthorized".equals(e11.str("code")),
                e11.status() + " " + e11.raw());
        Set<String> types = new HashSet<>();
        for (Map<String, Object> row : T.rows("SELECT DISTINCT event_type FROM t_audit_log WHERE user_id='"
                + T.TRACE_USER + "' AND session_id='" + SESSION + "' AND trace_id='" + TRACE
                + "' AND event_type LIKE 'action.%'")) {
            types.add(String.valueOf(row.get("event_type")));
        }
        check("L4.E11.2 已记录 action.card_issue / card_consumed / gate_reject / forward_ok",
                types.containsAll(List.of("action.card_issue", "action.card_consumed",
                        "action.gate_reject", "action.forward_ok")), types);

        assertLayerClean(fs);
    }

    // ================================================================ L5 宿主协同 19 项

    @Test
    void l5Host() {
        int fs = FAILS.size();
        T.Res h = get("/health");
        assertNotNull(h);

        T.Res cat = get("/onto/actions");
        JsonNode acts = cat.body().path("actions");
        check("L5.H1.1 返回 13 个动力层动作", cat.status() == 200 && acts.size() == 13,
                cat.status() + " " + acts.size());
        JsonNode a5 = null;
        for (JsonNode a : acts) if ("A-05".equals(a.path("actionId").asText())) a5 = a;
        check("L5.H1.2 A-05 中文名为「首付登记」",
                a5 != null && "首付登记".equals(a5.path("title").asText()),
                a5 == null ? null : a5.path("title").asText());
        boolean h13 = a5 != null
                && textList(a5.path("permission")).equals(List.of("role-C"))
                && "register".equals(a5.path("params").asText(null));
        check("L5.H1.3 目录带执行角色与参数族", h13,
                a5 == null ? null : a5.path("permission") + " " + a5.path("params"));
        JsonNode f0 = a5 == null ? null : a5.path("fields").path(0);
        boolean h14 = f0 != null && f0.has("name") && f0.has("label") && f0.has("type")
                && f0.has("enum") && f0.has("value");
        check("L5.H1.4 字段规格可直接渲染（name/label/type/enum/value）", h14, f0);

        // 跨库查询（业务表 pmg.t_project + 留痕表 onto.t_audit_log）：走平台库连接，业务表加库名前缀
        String P = T.scalar("SELECT p.id FROM pmg.t_project p WHERE p.sign_state='state-sign-signed' "
                + "AND p.first_state IS NULL AND p.milestone IS NOT NULL "
                + "AND NOT EXISTS (SELECT 1 FROM t_audit_log f WHERE f.user_id='" + T.TRACE_USER
                + "' AND f.session_id='" + SESSION + "' AND f.trace_id='" + TRACE + "' "
                + "AND f.event_type='external.receipt' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(f.payload_json,'$.domain'))='first' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(f.payload_json,'$.projectId'))=CAST(p.id AS CHAR)) "
                + "ORDER BY p.id LIMIT 1");
        String uid = "host01";
        T.Res card = call("/onto/actions/A-05", body("operator", op(uid),
                "params", body("projectId", P, "stage", "first")));
        String cid = card.str("cardId");
        check("L5.H2.1 出卡成功", card.status() == 200 && cid != null && !cid.isEmpty(),
                card.status() + " " + card.raw());
        List<String> actIds = new ArrayList<>();
        for (JsonNode a : card.body().path("actions")) actIds.add(a.path("id").asText());
        check("L5.H2.2 卡片带 title 与 actions 渲染契约",
                "首付登记".equals(card.str("title")) && actIds.equals(List.of("submit", "cancel")),
                card.str("title") + " " + actIds);
        check("L5.H2.3 卡片带 state 与 ttlRemaining",
                "open".equals(card.str("state")) && card.integer("ttlRemaining") > 0,
                card.str("state") + " " + card.str("ttlRemaining"));

        T.Res lst = get("/onto/cards?operator=" + uid + "&state=open");
        check("L5.H2.4 我的开放卡列表含该卡", lst.status() == 200 && containsCard(lst, cid),
                lst.status() + " " + lst.raw().substring(0, Math.min(160, lst.raw().length())));
        T.Res lst2 = get("/onto/cards?operator=someone-else&state=open");
        check("L5.H2.5 他人查不到我的卡", !containsCard(lst2, cid));

        T.Res v = get("/onto/cards/" + cid);
        check("L5.H2.6 单卡视图可重渲染",
                v.status() == 200 && "open".equals(v.str("state")) && "need_input".equals(v.str("status"))
                        && v.body().path("missing").size() == 2,
                v.status() + " " + v.str("state") + " " + v.body().path("missing").size());

        // H3 取消
        T.Res c1 = call("/onto/actions/A-05/card/cancel", body("operator", op(uid),
                "cardId", cid, "reason", "L5 测试"));
        check("L5.H3.1 取消成功", c1.status() == 200 && "cancelled".equals(c1.str("state")), c1.raw());
        T.Res v2 = get("/onto/cards/" + cid);
        check("L5.H3.2 取消后状态由事件推导为 cancelled",
                "cancelled".equals(v2.str("state")) && "closed".equals(v2.str("status")),
                v2.str("state") + " " + v2.str("status"));
        T.Res c2 = call("/onto/actions/A-05/card/cancel", body("operator", op(uid),
                "cardId", cid));
        check("L5.H3.3 重复取消幂等（200 + replayed）",
                c2.status() == 200 && c2.body().path("replayed").asBoolean(false), c2.raw());
        T.Res sub = call("/onto/actions/A-05/card", body("operator", op(uid),
                "cardId", cid, "fields", body("amount", 1000, "date", "2026-12-14", "voucherId", "V-L5")));
        check("L5.H3.4 取消后不能再提交（409 card_cancelled）",
                sub.status() == 409 && "card_cancelled".equals(sub.str("code")),
                sub.status() + " " + sub.raw());
        T.Res lg = get("/log/" + cid);
        List<String> evs = new ArrayList<>();
        for (JsonNode e : lg.body().path("events")) evs.add(e.path("event").asText());
        check("L5.H3.5 日志含 issue → cancelled 且无 consumed",
                !evs.isEmpty() && "card_issue".equals(evs.get(0)) && evs.contains("card_cancelled")
                        && !evs.contains("card_consumed"), evs);
        T.Res lst3 = get("/onto/cards?operator=" + uid + "&state=cancelled");
        check("L5.H3.6 state=cancelled 可查到", containsCard(lst3, cid));
        T.Res lst4 = get("/onto/cards?operator=" + uid + "&state=open");
        check("L5.H3.7 已取消卡不再出现在 open 列表", !containsCard(lst4, cid));

        // H4 归属
        T.Res card2 = call("/onto/actions/A-05", body("operator", op("host02"),
                "params", body("projectId", P, "stage", "first")));
        String cid2 = card2.str("cardId");
        T.Res h41 = call("/onto/actions/A-05/card/cancel", body("operator", op("host03"),
                "cardId", cid2));
        check("L5.H4.1 他人取消 → 409 card_mismatch",
                h41.status() == 409 && "card_mismatch".equals(h41.str("code")),
                h41.status() + " " + h41.raw());
        T.Res h42 = call("/onto/actions/A-01/card/cancel", body("operator", op("host02"),
                "cardId", cid2));
        check("L5.H4.2 动作不符 → 409 card_mismatch",
                h42.status() == 409 && "card_mismatch".equals(h42.str("code")),
                h42.status() + " " + h42.raw());
        // 清理：归属人取消
        call("/onto/actions/A-05/card/cancel", body("operator", op("host02"), "cardId", cid2));

        assertLayerClean(fs);
    }

    // ================================================================ 契约错误路径 8 项

    @Test
    void xContractErrors() throws Exception {
        int fs = FAILS.size();

        T.Res x1 = get("/onto/cards?state=bogus");
        boolean x1ok = x1.status() == 400 && "bad_state".equals(x1.str("code"));
        if (x1ok) {
            List<String> allowed = new ArrayList<>();
            for (JsonNode n : x1.body().path("allowed")) allowed.add(n.asText());
            x1ok = allowed.containsAll(List.of("open", "consumed", "cancelled", "expired", "all"));
        }
        check("X1 非法 state → 400 bad_state（含 allowed 五态）", x1ok, x1.status() + " " + x1.raw());

        T.Res x2 = get("/onto/cards/C0000000000000000000000000");
        check("X2 不存在的卡视图 → 404 card_not_found",
                x2.status() == 404 && "card_not_found".equals(x2.str("code")),
                x2.status() + " " + x2.raw());

        T.Res x3 = call("/onto/actions/A-05/card", body("operator", op("caiwu01"),
                "cardId", "C0000000000000000000000000", "fields", body("_confirm", true)));
        check("X3 不存在的卡回填 → 404 card_not_found",
                x3.status() == 404 && "card_not_found".equals(x3.str("code")),
                x3.status() + " " + x3.raw());

        T.Res x4 = T.call(T.T3, "/onto/actions/A-05", "{", null, 30);
        check("X4 非法 JSON → 400 bad_json",
                x4.status() == 400 && "bad_json".equals(x4.str("code")), x4.status() + " " + x4.raw());

        T.Res x5 = call("/onto/bogus", body());
        check("X5 未知 POST 路由 → 404 unknown_route",
                x5.status() == 404 && "unknown_route".equals(x5.str("code")),
                x5.status() + " " + x5.raw());

        String huge = "{\"pad\":\"" + "x".repeat(270000) + "\"}";
        T.Res x6 = T.call(T.T3, "/onto/actions/A-05", huge, null, 30);
        check("X6 请求体超 256KB → 413 too_large",
                x6.status() == 413 && "too_large".equals(x6.str("code")), x6.status() + " " + x6.raw());

        // X7 判据加载失败 fail-closed：另起实例指向不可用定义库
        int altPort = 7394;
        Map<String, String> env = new LinkedHashMap<>();
        env.put("AC_PORT", String.valueOf(altPort));
        env.put("AC_DEF", "http://127.0.0.1:7299/sparql");
        Process alt = T.spawnJar("onto_actions.jar", env);
        boolean x7ok = false;
        String x7detail = "";
        try {
            String altBase = "http://127.0.0.1:" + altPort;
            long deadline = System.currentTimeMillis() + 30000;
            T.Res resp = null;
            while (System.currentTimeMillis() < deadline) {
                resp = T.call(altBase, "/health", null, 5);
                if (resp.status() != 0) break;
                Thread.sleep(300);
            }
            if (resp != null && resp.status() == 503 && "dependency_unavailable".equals(resp.str("code"))
                    && "rejected".equals(resp.str("status"))) {
                x7ok = true;
                x7detail = resp.raw();
            } else {
                x7detail = resp == null ? "no response" : resp.status() + " " + resp.raw();
            }
        } finally {
            T.stop(alt);
        }
        check("X7 判据加载失败 → 503 dependency_unavailable（fail-closed）", x7ok, x7detail);

        T.Res x8 = call("/onto/actions/A-99", body("operator", op("fzr01"), "params", body()));
        check("X8 未声明动作 → 404 unknown_action",
                x8.status() == 404 && "unknown_action".equals(x8.str("code")),
                x8.status() + " " + x8.raw());

        assertLayerClean(fs);
    }
}
