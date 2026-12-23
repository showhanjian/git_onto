package org.onto.common;

/**
 * 统一错误码（design §6.3 / §8）。字段与现网 JSON 信封一致，不新增字段。
 * 上游异常 → HTTP 状态映射：
 *   - Fuseki 语法/语义错 → 400 query_invalid
 *   - Ontop 不支持构造/重写失败 → 502 rewrite_unavailable
 *   - 连不上 → 503 dependency_unavailable
 *   - 超时 → 504 timeout
 *   - 身份：401 unauthorized / 403 no_permission
 *   - SQL：1062 幂等冲突 / 1142 权限拒 / 1644(45000) 审计拒改
 * 禁止裸 500：所有对外错误必须映射为下表中的具名错误码。
 */
public enum ErrorCode {
    QUERY_INVALID(400, "query_invalid"),
    QUERY_EMPTY(400, "query_empty"),
    QUERY_NOT_SINGLE(400, "query_not_single"),
    QUERY_NOT_SELECT(400, "query_not_select"),
    UNAUTHORIZED(401, "unauthorized"),
    NO_PERMISSION(403, "no_permission"),
    NOT_FOUND(404, "not_found"),
    IDEMPOTENT_CONFLICT(409, "idempotent_conflict"),   // SQL 1062
    REWRITE_UNAVAILABLE(502, "rewrite_unavailable"),
    DEPENDENCY_UNAVAILABLE(503, "dependency_unavailable"), // 含 SQL 1142
    TIMEOUT(504, "timeout"),
    AUDIT_REJECTED(409, "audit_rejected"),             // SQL 1644 / SIGNAL 45000
    INTERNAL(500, "internal");                          // 仅兜底，禁裸 500

    private final int httpStatus;
    private final String code;

    ErrorCode(int httpStatus, String code) {
        this.httpStatus = httpStatus;
        this.code = code;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String code() {
        return code;
    }

    /** SQLState/SQL errno → ErrorCode（design §6.3 SQL 异常映射）。 */
    public static ErrorCode fromSqlError(int errno) {
        switch (errno) {
            case 1062: return IDEMPOTENT_CONFLICT;
            case 1142:
            case 1143: return DEPENDENCY_UNAVAILABLE;
            case 1644: return AUDIT_REJECTED;
            default: return INTERNAL;
        }
    }
}
