package org.onto.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.alibaba.druid.pool.DruidDataSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一留痕写入口：所有服务经 onto_app 调 sp_event_append 写 t_audit_log，
 * 由过程在同事务内锁末行、分配 biz_seq、计算哈希链并处理 _idem 幂等。
 * 写不进即抛 503 dependency_unavailable（fail-closed）。
 */
public final class EventLogWriter {
    private static final ObjectMapper M = new ObjectMapper();
    private final DruidDataSource ds;

    public EventLogWriter(DbConfig cfg) {
        this.ds = cfg.dataSource("onto_app", "ONTO_APP_PASSWORD", 8);
    }

    public record Result(long eventId, long bizSeq, String rowHash) {
        public boolean dedupHit() {
            return eventId == 0;
        }
    }

    /** payload 内 _idem 作为业务幂等键（可空）。 */
    public Result append(TraceContext ctx, String eventType, Map<String, Object> payload) {
        Object idem = payload == null ? null : payload.get("_idem");
        return append(ctx, eventType, payload, idem == null ? null : String.valueOf(idem));
    }

    public Result append(TraceContext ctx, String eventType, Map<String, Object> payload, String dedupKey) {
        String json;
        try {
            json = M.writeValueAsString(payload == null ? new LinkedHashMap<>() : payload);
        } catch (Exception e) {
            throw new IllegalStateException("留痕 payload 序列化失败", e);
        }
        String sql = "CALL sp_event_append(?,?,?,?,?,?)";
        try (Connection c = ds.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, ctx.userId);
            ps.setString(2, ctx.sessionId);
            ps.setString(3, ctx.traceId);
            ps.setString(4, eventType);
            ps.setString(5, json);
            if (dedupKey == null || dedupKey.isEmpty()) ps.setNull(6, java.sql.Types.VARCHAR);
            else ps.setString(6, dedupKey);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return new Result(rs.getLong("event_id_"), rs.getLong("biz_seq_"), rs.getString("row_hash_"));
                }
            }
            throw new SQLException("sp_event_append 未返回结果");
        } catch (SQLException e) {
            ErrorCode ec = ErrorCode.fromSqlError(e.getErrorCode());
            throw new ApiException(ec, "留痕写入失败(" + e.getErrorCode() + "): " + e.getMessage());
        }
    }

    /** 按三元组与事件类型查询留痕（只读，供卡片/回执/授权码状态推导）。 */
    public java.util.List<Map<String, Object>> query(String sql, Object... params) {
        java.util.List<Map<String, Object>> out = new java.util.ArrayList<>();
        try (Connection c = ds.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                int n = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= n; i++) row.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
                    out.add(row);
                }
            }
        } catch (SQLException e) {
            ErrorCode ec = ErrorCode.fromSqlError(e.getErrorCode());
            throw new ApiException(ec, "留痕查询失败(" + e.getErrorCode() + "): " + e.getMessage());
        }
        return out;
    }
}
