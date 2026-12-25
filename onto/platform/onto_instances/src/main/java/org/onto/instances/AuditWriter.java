package org.onto.instances;

import org.onto.common.ApiException;
import org.onto.common.EventLogWriter;
import org.onto.common.TraceContext;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 查询侧留痕：经 sp_event_append 追加 query.result 到 t_audit_log（统一留痕表）。
 * 拒绝也写审计；留痕写不进则抛 503 dependency_unavailable（结果不返回）。
 */
public class AuditWriter {
    private final EventLogWriter log;
    private static final String TPL_VERSION = "v4.0.0";
    private static final String MAP_VERSION = "obda-8";

    public AuditWriter(org.onto.common.DbConfig cfg) {
        this.log = new EventLogWriter(cfg);
    }

    /** 生成 26 位请求号（现网 regNo 口径）。 */
    public static String newRequestId() {
        String u = UUID.randomUUID().toString().replace("-", "").toUpperCase();
        return u.substring(0, 26);
    }

    /** 追加一条 query.result 留痕；返回 biz_seq_（0 表示幂等命中）。 */
    public long append(TraceContext ctx, String event, String requestId, String user, String role,
                       String sparql, String decision, String reason, int status,
                       int rows, int elapsedMs, String ip) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("regNo", requestId);
        p.put("event", event);
        p.put("user", user == null ? "" : user);
        p.put("role", role == null ? "" : role);
        p.put("sparqlFinal", sparql == null ? "" : sparql);
        p.put("decision", decision);
        p.put("denyReason", reason == null ? "" : (reason.length() > 128 ? reason.substring(0, 128) : reason));
        p.put("httpStatus", status);
        p.put("rowCount", rows);
        p.put("elapsedMs", elapsedMs);
        p.put("mappingVersion", MAP_VERSION);
        p.put("ontoVersion", TPL_VERSION);
        p.put("clientIp", ip == null ? "127.0.0.1" : ip);
        try {
            return log.append(ctx, "query." + event, p).bizSeq();
        } catch (ApiException e) {
            throw new ApiException(e.error(), "审计写入失败: " + e.detail(), e);
        }
    }
}
