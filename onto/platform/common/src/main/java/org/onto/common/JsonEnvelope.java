package org.onto.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/** JSON 信封（design S-2）：统一成功/错误响应结构，字段与现网一致。 */
public final class JsonEnvelope {
    private static final ObjectMapper M = new ObjectMapper();

    private JsonEnvelope() {}

    /** 成功响应：status=ok + 业务字段（保持插入顺序）。 */
    public static Map<String, Object> ok(Map<String, Object> data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "ok");
        if (data != null) m.putAll(data);
        return m;
    }

    /** 健康检查响应沿用现网字段（ok/service/...），不强制 status 字段。 */
    public static Map<String, Object> health(String service, Map<String, Object> extra) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("service", service);
        if (extra != null) m.putAll(extra);
        return m;
    }

    public static String toJson(Object obj) {
        try {
            return M.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }
}
