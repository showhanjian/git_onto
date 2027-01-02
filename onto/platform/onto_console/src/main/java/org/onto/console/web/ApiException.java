package org.onto.console.web;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 携带 HTTP 语义的业务异常，由 {@link GlobalExceptionHandler} 统一转为错误包：
 * {"error":{"code":"...","message":"...","details":{...}}}
 * details 按需承载 field / key / line / column / refs 等定位信息。
 */
public class ApiException extends RuntimeException {

    private final ErrorCode error;
    private final Map<String, Object> details;

    public ApiException(ErrorCode error, String message) {
        this(error, message, Map.of());
    }

    public ApiException(ErrorCode error, String message, Map<String, Object> details) {
        super(error.code() + ": " + message);
        this.error = error;
        this.details = details == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }

    public ErrorCode error() {
        return error;
    }

    public String message() {
        return super.getMessage().substring(error.code().length() + 2);
    }

    public Map<String, Object> details() {
        return details;
    }

    public Map<String, Object> payload() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", error.code());
        body.put("message", message());
        if (!details.isEmpty()) {
            body.put("details", details);
        }
        Map<String, Object> wrap = new LinkedHashMap<>();
        wrap.put("error", body);
        return wrap;
    }

    public static ApiException of(ErrorCode code, String message, String key, Object value) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put(key, value);
        return new ApiException(code, message, d);
    }
}
