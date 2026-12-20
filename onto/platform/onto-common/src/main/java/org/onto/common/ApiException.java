package org.onto.common;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 携带 HTTP 语义的异常，贯穿所有服务。对外序列化为现网错误信封：
 *   {"status":"rejected","code":"<code>","detail":"<detail>"}
 */
public class ApiException extends RuntimeException {
    private final ErrorCode error;
    private final String detail;

    public ApiException(ErrorCode error, String detail) {
        super(error.code() + ": " + detail);
        this.error = error;
        this.detail = detail;
    }

    public ApiException(ErrorCode error, String detail, Throwable cause) {
        super(error.code() + ": " + detail, cause);
        this.error = error;
        this.detail = detail;
    }

    public ErrorCode error() {
        return error;
    }

    public int httpStatus() {
        return error.httpStatus();
    }

    public String detail() {
        return detail;
    }

    /** 现网错误信封（字段集固定，不新增）。 */
    public Map<String, Object> payload() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "rejected");
        m.put("code", error.code());
        m.put("detail", detail);
        return m;
    }

    // 常用工厂
    public static ApiException queryInvalid(String d) {
        return new ApiException(ErrorCode.QUERY_INVALID, d);
    }

    public static ApiException rewriteUnavailable(String d) {
        return new ApiException(ErrorCode.REWRITE_UNAVAILABLE, d);
    }

    public static ApiException dependencyUnavailable(String d) {
        return new ApiException(ErrorCode.DEPENDENCY_UNAVAILABLE, d);
    }

    public static ApiException timeout(String d) {
        return new ApiException(ErrorCode.TIMEOUT, d);
    }

    public static ApiException unauthorized(String d) {
        return new ApiException(ErrorCode.UNAUTHORIZED, d);
    }

    public static ApiException noPermission(String d) {
        return new ApiException(ErrorCode.NO_PERMISSION, d);
    }
}
