package org.onto.ext;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.onto.common.OntoExchange;
import org.onto.common.OntoHandler;
import org.onto.common.TraceContext;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 外部桩端点（T3-5a/b，1:1 对齐原型 graphdb/t3/ext_services.py）：
 * 单端口 7311 按路径首段 {@code /{domain}/} 分派后，本 Handler 看到的是去掉域前缀后的路径：
 * GET  /health        → 健康检查（域信息由本 Handler 返回）
 * GET  /facts/{id}    → 权威回执（200 / 404）
 * POST /{path}/{verb} → 登记/变更/完成/作废（Idempotency-Key 幂等、If-Match CAS、状态机与账实校验）
 * 完成（confirm）在无外部登记回执时，按业务库项目现状（本域可完成态）补种 version=0 基线放行，
 * 以支持迁移 / 历史项目续跑；其余状态仍按 409 state_conflict 拒绝。
 * 每域一个实例；主键 (domain, project_id) 与 (user, session, trace, domain, project_id) 回执隔离。
 */
public class ExtHandler implements OntoHandler {
    private static final Pattern ID_RE = Pattern.compile("^\\d{1,20}$");
    private static final Pattern CODE_RE = Pattern.compile("^[A-Za-z0-9_.\\-]{1,64}$");
    private static final Pattern DOC_RE = Pattern.compile("^[A-Za-z0-9_.\\-/]{1,64}$");
    private static final Pattern DATE_RE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final int MAX_BODY = 65536;

    private final String domain;
    private final String system;
    private final Map<String, String> stateMap; // state → ontoState
    private final String finalState;
    private final String startState;
    private final Map<String, String> routes;   // path regex → verb
    private final ExtStore store;
    private final BizFactWriter facts;
    private final ObjectMapper M = new ObjectMapper();

    ExtHandler(String domain, String system, Map<String, String> stateMap, String finalState,
               String startState, Map<String, String> routes, ExtStore store, BizFactWriter facts) {
        this.domain = domain;
        this.system = system;
        this.stateMap = stateMap;
        this.finalState = finalState;
        this.startState = startState;
        this.routes = routes;
        this.store = store;
        this.facts = facts;
    }

    /** 业务拒绝（映射为 {status:"rejected", code, message, detail}）。 */
    static class Reject extends RuntimeException {
        final int http;
        final String code;
        final Object detail;

        Reject(int http, String code, String message, Object detail) {
            super(message);
            this.http = http;
            this.code = code;
            this.detail = detail;
        }
    }

    @Override
    public void handle(OntoExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            if ("GET".equalsIgnoreCase(ex.getRequestMethod())) {
                handleGet(ex, path);
                return;
            }
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                send(ex, 404, Map.of("status", "rejected", "code", "not_found", "detail", Map.of("path", path)));
                return;
            }
            String raw = readBody(ex);
            if (raw.length() > MAX_BODY) {
                send(ex, 413, Map.of("status", "rejected", "code", "too_large"));
                return;
            }
            JsonNode body;
            try {
                body = raw.isBlank() ? M.createObjectNode() : M.readTree(raw);
                if (body == null || !body.isObject()) body = M.createObjectNode();
            } catch (Exception e) {
                send(ex, 400, Map.of("status", "rejected", "code", "param_invalid", "message", "body 不是合法 JSON"));
                return;
            }
            for (Map.Entry<String, String> e : routes.entrySet()) {
                Matcher m = Pattern.compile(e.getKey()).matcher(path);
                if (!m.matches()) continue;
                String pid = m.group(1);
                try {
                    Map<String, Object> payload = handle(pid, e.getValue(), body, ex.getRequestHeaders());
                    send(ex, 200, payload);
                } catch (Reject r) {
                    sendReject(ex, r);
                } catch (Exception e2) {
                    send(ex, 500, mapOf("status", "rejected", "code", "external_fault",
                            "message", String.valueOf(e2.getMessage() == null ? e2 : e2.getMessage()).substring(0,
                                    Math.min(200, String.valueOf(e2.getMessage() == null ? e2 : e2.getMessage()).length()))));
                }
                return;
            }
            send(ex, 404, mapOf("status", "rejected", "code", "not_found", "detail", mapOf("path", path)));
        } catch (Exception e) {
            send(ex, 500, mapOf("status", "rejected", "code", "external_fault",
                    "message", String.valueOf(e.getMessage()).substring(0, Math.min(200, String.valueOf(e.getMessage()).length()))));
        } finally {
            ex.close();
        }
    }

    private void handleGet(OntoExchange ex, String path) throws IOException {
        if ("/health".equals(path)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.put("service", "onto_connectors");
            m.put("domain", domain);
            m.put("system", system);
            send(ex, 200, m);
            return;
        }
        Matcher fm = Pattern.compile("^/facts/([^/]+)$").matcher(path);
        if (!fm.matches()) {
            send(ex, 404, mapOf("status", "rejected", "code", "not_found"));
            return;
        }
        String pid = fm.group(1);
        TraceContext ctx = TraceContext.from(ex.getRequestHeaders());
        Map<String, Object> row = store.fetch(ctx, domain, pid);
        if (row == null) {
            send(ex, 404, mapOf("status", "rejected", "code", "not_found", "detail", mapOf("projectId", pid)));
            return;
        }
        send(ex, 200, ExtStore.receipt(domain, system, pid, row, true));
    }

    // ---------------------------------------------------------------- 业务

    private Map<String, Object> handle(String pid, String verb, JsonNode body, OntoExchange.OntoHeaders headers) {
        if (!ID_RE.matcher(pid).matches()) {
            throw new Reject(400, "param_invalid", "projectId 须为内部序号（数字）", Map.of());
        }
        String idem = header(headers, "Idempotency-Key");
        if (idem == null || idem.trim().isEmpty()) {
            throw new Reject(400, "param_invalid", "缺少 Idempotency-Key", Map.of());
        }
        idem = idem.trim();
        TraceContext ctx = TraceContext.from(headers);
        Map<String, Object> row = store.fetch(ctx, domain, pid);
        boolean hasAmt = hasVal(body, "amount");
        BigDecimal amount = hasAmt ? amountOf(get(body, "amount")) : null;
        String codeIn = projectCode(get(body, "projectCode"));
        String nameIn = hasVal(body, "projectName") ? projectName(get(body, "projectName")) : null;

        // 幂等重放：同键 → 原回执
        if (row != null && idem.equals(row.get("idemKey"))) {
            return ExtStore.receipt(domain, system, pid, row, true);
        }

        String ifMatch = header(headers, "If-Match");
        if (ifMatch != null && !ifMatch.trim().isEmpty() && row != null
                && !ifMatch.trim().equals(String.valueOf(row.get("version")))) {
            throw new Reject(409, "version_conflict", "版本不一致",
                    mapOf("expectedVersion", row.get("version"), "ifMatch", ifMatch.trim()));
        }

        // 完成动作续跑：无外部回执（迁移 / 历史项目）时按业务库现有状态补种 version=0 基线
        if ("confirm".equals(verb) && row == null) row = seedConfirmRow(pid);

        String curCode = row == null ? null : (String) row.get("projectCode");
        BigDecimal curAmt = row == null || row.get("amount") == null
                ? null : BigDecimal.valueOf(((Number) row.get("amount")).doubleValue());
        String vState, vDocNo, vBankRef = null, vConclusion = null, vCode;
        BigDecimal vAmount;
        String vDate;

        if ("register".equals(verb)) {
            if (row != null) {
                throw new Reject(409, "state_conflict", "已存在，不能重复登记", mapOf("state", row.get("state")));
            }
            if ("contract".equals(domain) && (nameIn == null || nameIn.isEmpty())) {
                throw new Reject(400, "param_invalid", "projectName 缺失", Map.of());
            }
            vState = startState;
            vAmount = amount;
            vDate = hasVal(body, "date") ? dateOf(get(body, "date")) : null;
            // 登记时无凭证：docNo 可空（仅外部回执留痕，不挂凭证）
            vDocNo = hasText(body, "docNo") ? docOf(get(body, "docNo"), "docNo") : null;
            vCode = codeIn;
        } else if ("amend".equals(verb)) {
            if (row == null) {
                throw new Reject(409, "state_conflict", "尚无登记，不能变更", Map.of());
            }
            if (finalState.equals(row.get("state"))) {
                throw new Reject(409, "state_conflict", "已终态，不能变更", mapOf("state", row.get("state")));
            }
            vState = (String) row.get("state");
            vAmount = amount != null ? amount : (curAmt != null ? curAmt : BigDecimal.ZERO);
            vDate = hasVal(body, "date") ? dateOf(get(body, "date")) : (String) row.get("date");
            vDocNo = hasText(body, "docNo") ? docOf(get(body, "docNo"), "docNo") : (String) row.get("docNo");
            vBankRef = (String) row.get("bankRef");
            vConclusion = (String) row.get("conclusion");
            vCode = codeIn != null ? codeIn : curCode;
        } else if ("void".equals(verb)) {
            if (!"contract".equals(domain)) {
                throw new Reject(400, "param_invalid", "仅合同服务支持作废", Map.of());
            }
            if (row == null) {
                throw new Reject(409, "state_conflict", "尚无登记，不能作废", Map.of());
            }
            if ("void".equals(row.get("state"))) {
                throw new Reject(409, "duplicate", "已作废，不能重复作废", mapOf("state", row.get("state")));
            }
            vState = "void";
            vAmount = curAmt;
            vDate = (String) row.get("date");
            vDocNo = (String) row.get("docNo");
            vBankRef = null;
            String reason = get(body, "reason");
            if (reason == null || reason.isEmpty()) reason = "void";
            vConclusion = reason.substring(0, Math.min(64, reason.length()));
            vCode = curCode;
        } else { // confirm
            if (row == null) {
                throw new Reject(409, "state_conflict", "尚无登记，不能完成", Map.of());
            }
            if (finalState.equals(row.get("state"))) {
                throw new Reject(409, "duplicate", "已完成，不能重复完成", mapOf("state", row.get("state")));
            }
            if ("acceptance".equals(domain)) {
                String concl = get(body, "conclusion");
                concl = concl == null ? "" : concl.toLowerCase();
                if (!"pass".equals(concl) && !"fail".equals(concl)) {
                    throw new Reject(400, "param_invalid", "conclusion 须为 pass|fail", Map.of());
                }
                if ("fail".equals(concl)) {
                    throw new Reject(422, "business_rejected", "验收结论为 fail，不落完成态", mapOf("conclusion", "fail"));
                }
                vState = "passed";
                vAmount = amount != null ? amount : (curAmt != null ? curAmt : BigDecimal.ZERO);
                vDate = hasVal(body, "date") ? dateOf(get(body, "date")) : (String) row.get("date");
                vDocNo = docOf(hasText(body, "docNo") ? get(body, "docNo") : row.get("docNo"), "docNo");
                vConclusion = "pass";
                vCode = curCode;
            } else if ("contract".equals(domain)) {
                String effCode = codeIn != null ? codeIn : curCode;
                if (effCode == null || effCode.isEmpty()) {
                    throw new Reject(400, "param_invalid", "签约完成必须确认 projectCode（不得为空）", Map.of());
                }
                if (amount != null && curAmt != null
                        && amount.subtract(curAmt).abs().compareTo(new BigDecimal("0.01")) > 0) {
                    throw new Reject(422, "business_rejected", "完成金额与登记金额不一致",
                            mapOf("registered", curAmt, "confirmed", amount));
                }
                vState = "effective";
                vAmount = amount != null ? amount : (curAmt != null ? curAmt : BigDecimal.ZERO);
                vDate = hasVal(body, "date") ? dateOf(get(body, "date")) : (String) row.get("date");
                vDocNo = docOf(hasText(body, "docNo") ? get(body, "docNo") : row.get("docNo"), "docNo");
                vCode = effCode;
            } else {
                String bank = docOf(get(body, "bankRef"), "bankRef");
                vState = "received";
                vAmount = amount != null ? amount : (curAmt != null ? curAmt : BigDecimal.ZERO);
                vDate = hasVal(body, "date") ? dateOf(get(body, "date")) : (String) row.get("date");
                vDocNo = docOf(hasText(body, "docNo") ? get(body, "docNo") : row.get("docNo"), "docNo");
                vBankRef = bank;
                vCode = curCode;
            }
        }

        int ver = row == null ? 1 : ((Number) row.get("version")).intValue() + 1;
        String receiptNo = "RCPT-" + system.substring(0, Math.min(4, system.length())).toUpperCase()
                + "-" + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        String onto = stateMap.get(vState);
        if (onto == null) onto = stateMap.getOrDefault("effective", "");
        // 业务事实回写（权威业务服务职责）：先写业务库（单事务），再写平台审计
        Map<String, String> rf = new LinkedHashMap<>();
        rf.put("amount", vAmount == null ? null : vAmount.toPlainString());
        rf.put("date", vDate);
        rf.put("docNo", vDocNo);
        rf.put("conclusion", vConclusion);
        String op = header(headers, "X-Onto-Operator");
        rf.put("operator", op == null || op.isEmpty() ? ctx.userId : op);
        rf.put("trackingInfo", get(body, "trackingInfo"));
        rf.put("actualMeeting", get(body, "actualMeeting"));
        rf.put("demandDept", get(body, "demandDept"));
        rf.put("workload", get(body, "workload"));
        rf.put("projectType", get(body, "projectType"));
        rf.put("projectName", get(body, "projectName"));
        rf.put("projectCode", vCode);
        if (facts != null) facts.apply(domain, verb, Long.parseLong(pid), rf);
        store.write(ctx, domain, Long.parseLong(pid), vCode, vState, onto, vAmount, vDate, vDocNo,
                vBankRef, vConclusion, ver, idem, receiptNo);
        Map<String, Object> fresh = store.fetch(ctx, domain, pid);
        return ExtStore.receipt(domain, system, pid, fresh, false);
    }

    /**
     * 完成动作续跑基线：外部回执按 (user, session, trace, domain, projectId) 隔离，
     * 迁移 / 历史项目在本平台无登记留痕，confirm 时 row 为空。此时读取业务库现状，
     * 仅当项目存在且处于本域可完成态（签约待签 / 首付待收 / 验收待验 / 尾款待收）时，
     * 以 version=0 的合成基线放行，使本次完成动作写出 version=1 回执；其他状态仍按 409 拒绝。
     */
    private Map<String, Object> seedConfirmRow(String pid) {
        if (facts == null) return null;
        Map<String, Object> snap = facts.confirmSeed(domain, Long.parseLong(pid));
        if (snap == null) return null;
        String expected = stateMap.get(startState);
        if (expected == null || !expected.equals(snap.get("bizState"))) return null;
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("state", startState);
        row.put("ontoState", expected);
        row.put("projectCode", snap.get("projectCode"));
        row.put("amount", snap.get("amount"));
        row.put("date", snap.get("date"));
        row.put("bizDate", snap.get("date"));
        row.put("docNo", null);
        row.put("bankRef", null);
        row.put("conclusion", null);
        row.put("version", 0);
        row.put("ver", 0);
        row.put("idemKey", null);
        row.put("receiptNo", null);
        return row;
    }

    // ---------------------------------------------------------------- 入参校验（对齐原型）

    private static BigDecimal amountOf(String v) {
        BigDecimal d;
        try {
            d = new BigDecimal(v.trim());
        } catch (Exception e) {
            throw new Reject(400, "param_invalid", "amount 不是合法数值", Map.of());
        }
        if (d.compareTo(BigDecimal.ZERO) <= 0) {
            throw new Reject(400, "param_invalid", "amount 须大于 0", Map.of());
        }
        return d.setScale(2, RoundingMode.HALF_UP);
    }

    private static String dateOf(String v) {
        if (v == null || !DATE_RE.matcher(v).matches()) {
            throw new Reject(400, "param_invalid", "date 须为 YYYY-MM-DD", Map.of());
        }
        try {
            LocalDate.parse(v);
        } catch (DateTimeParseException e) {
            throw new Reject(400, "param_invalid", "date 不是合法日期", Map.of());
        }
        return v;
    }

    private static String docOf(Object v, String name) {
        String s = v == null ? "" : String.valueOf(v);
        if (!DOC_RE.matcher(s).matches()) {
            throw new Reject(400, "param_invalid", name + " 缺失或含非法字符", Map.of());
        }
        return s;
    }

    private static String projectName(String v) {
        String s = v == null ? "" : v.trim();
        if (s.length() < 1 || s.length() > 256) {
            throw new Reject(400, "param_invalid", "projectName 非法（1..256 字，禁控制字符）", Map.of());
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < 32) {
                throw new Reject(400, "param_invalid", "projectName 非法（1..256 字，禁控制字符）", Map.of());
            }
        }
        return s;
    }

    private static String projectCode(String v) {
        if (v == null) return null;
        String s = v.trim();
        if (s.isEmpty()) return null;
        if (!CODE_RE.matcher(s).matches()) {
            throw new Reject(400, "param_invalid", "projectCode 非法（非空时须为 1..64 位字母数字_.-）", Map.of());
        }
        return s;
    }

    // ---------------------------------------------------------------- 工具

    private static String header(OntoExchange.OntoHeaders h, String name) {
        List<String> vs = h.get(name);
        if (vs == null || vs.isEmpty()) {
            for (Map.Entry<String, List<String>> e : h.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && !e.getValue().isEmpty()) {
                    return e.getValue().get(0);
                }
            }
            return null;
        }
        return vs.get(0);
    }

    private static String get(JsonNode body, String k) {
        if (body == null || !body.has(k) || body.get(k).isNull()) return null;
        JsonNode n = body.get(k);
        return n.isValueNode() ? n.asText() : n.toString();
    }

    private static boolean hasVal(JsonNode body, String k) {
        String v = get(body, k);
        return v != null && !v.isEmpty();
    }

    private static boolean hasText(JsonNode body, String k) {
        return hasVal(body, k);
    }

    private static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private void sendReject(OntoExchange ex, Reject r) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "rejected");
        m.put("code", r.code);
        m.put("message", r.getMessage());
        m.put("detail", r.detail == null ? Map.of() : r.detail);
        send(ex, r.http, m);
    }

    private String readBody(OntoExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            return bos.toString(StandardCharsets.UTF_8);
        }
    }

    private static void send(OntoExchange ex, int status, Object body) throws IOException {
        byte[] data = new ObjectMapper().writeValueAsBytes(body);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }
}
