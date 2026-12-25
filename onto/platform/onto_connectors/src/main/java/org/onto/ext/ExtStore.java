package org.onto.ext;

import org.onto.common.DbConfig;
import org.onto.common.EventLogWriter;
import org.onto.common.TraceContext;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 外部桩回执访问（统一留痕 t_audit_log 的 external.receipt 事件）。
 * 按宿主三元组 (user_id, session_id, trace_id) + domain + projectId 取该流程最新回执；
 * 幂等键 idem_key 由 payload._idem 承载，sp_event_append 同事务内去重。
 */
public class ExtStore {
    private final EventLogWriter log;

    public ExtStore(DbConfig cfg) {
        this.log = new EventLogWriter(cfg);
    }

    /** 取该流程下某 domain + projectId 的最新回执事件；无则 null。 */
    public Map<String, Object> fetch(TraceContext ctx, String domain, String projectId) {
        if (projectId == null || !projectId.matches("^\\d{1,20}$")) return null;
        String sql = "SELECT payload_json FROM t_audit_log "
                + "WHERE user_id=? AND session_id=? AND trace_id=? AND event_type='external.receipt' "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.domain'))=? "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.projectId'))=? "
                + "ORDER BY biz_seq DESC LIMIT 1";
        List<Map<String, Object>> rows = log.query(sql, ctx.userId, ctx.sessionId, ctx.traceId, domain, projectId);
        if (rows.isEmpty()) return null;
        return normalize(fromJson(String.valueOf(rows.get(0).get("payload_json"))));
    }

    /** 将事件 payload 归一为 ExtensionHandler 期望的当前回执行（version 数值 / date / amount 数值）。 */
    private static Map<String, Object> normalize(Map<String, Object> p) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("state", p.get("state"));
        row.put("ontoState", p.get("ontoState"));
        Object amt = p.get("amount");
        row.put("amount", amt == null || String.valueOf(amt).isEmpty()
                ? null : new BigDecimal(String.valueOf(amt)));
        row.put("date", p.get("bizDate"));
        row.put("bizDate", p.get("bizDate"));
        row.put("docNo", p.get("docNo"));
        row.put("bankRef", p.get("bankRef"));
        row.put("conclusion", p.get("conclusion"));
        Object ver = p.get("ver");
        row.put("version", ver == null ? 1 : Integer.parseInt(String.valueOf(ver)));
        row.put("ver", row.get("version"));
        row.put("idemKey", p.get("idemKey"));
        row.put("projectCode", p.get("projectCode"));
        row.put("receiptNo", p.get("receiptNo"));
        return row;
    }

    /** 兼容旧调用：双精度金额入口。 */
    public void upsert(TraceContext ctx, String domain, long projectId, String projectCode, String state,
                       String ontoState, Double amount, String bizDate, String docNo,
                       String bankRef, String conclusion, int ver, String idemKey, String receiptNo) {
        write(ctx, domain, projectId, projectCode, state, ontoState,
                amount == null ? null : BigDecimal.valueOf(amount), bizDate, docNo,
                bankRef, conclusion, ver, idemKey, receiptNo);
    }

    /** 追加一条 external.receipt 事件（_idem=idemKey 幂等）。 */
    public void write(TraceContext ctx, String domain, long projectId, String projectCode, String state,
                      String ontoState, BigDecimal amount, String bizDate, String docNo,
                      String bankRef, String conclusion, int ver, String idemKey, String receiptNo) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("_idem", idemKey);
        p.put("domain", domain);
        p.put("projectId", String.valueOf(projectId));
        p.put("projectCode", projectCode);
        p.put("state", state);
        p.put("ontoState", ontoState);
        p.put("amount", amount == null ? null : amount.toPlainString());
        p.put("bizDate", bizDate);
        p.put("docNo", docNo);
        p.put("bankRef", bankRef);
        p.put("conclusion", conclusion);
        p.put("ver", ver);
        p.put("idemKey", idemKey);
        p.put("receiptNo", receiptNo);
        log.append(ctx, "external.receipt", p, idemKey);
    }

    private static Map<String, Object> fromJson(String json) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(json,
                    new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            throw new RuntimeException("回执 JSON 解析失败: " + e.getMessage(), e);
        }
    }

    /** 权威回执（字段与 svc-ext-* 一致；receivedAt 到秒）。 */
    public static Map<String, Object> receipt(String domain, String system, String projectId,
                                              Map<String, Object> row, boolean replayed) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("receiptId", row.get("receiptNo"));
        m.put("status", "applied");
        Map<String, Object> auth = new LinkedHashMap<>();
        auth.put("system", system);
        auth.put("domain", domain);
        auth.put("projectId", Long.parseLong(projectId));
        auth.put("projectCode", row.get("projectCode"));
        auth.put("state", row.get("state"));
        auth.put("ontoState", row.get("ontoState"));
        Object amt = row.get("amount");
        auth.put("amount", amt == null ? null : new BigDecimal(String.valueOf(amt)).doubleValue());
        auth.put("date", row.get("bizDate"));
        auth.put("docNo", row.get("docNo"));
        auth.put("bankRef", row.get("bankRef"));
        auth.put("conclusion", row.get("conclusion"));
        auth.put("version", row.get("ver"));
        m.put("authoritative", auth);
        Map<String, Object> echo = new LinkedHashMap<>();
        echo.put("idempotencyKey", row.get("idemKey"));
        echo.put("replayed", replayed);
        m.put("echo", echo);
        m.put("receivedAt", OffsetDateTime.now(ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        return m;
    }
}
