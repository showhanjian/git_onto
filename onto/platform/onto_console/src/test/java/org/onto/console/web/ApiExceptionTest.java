package org.onto.console.web;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiExceptionTest {

    @Test
    void 错误包结构为error包裹code_message_details() {
        ApiException e = ApiException.of(ErrorCode.PROFILE_TTL_MISMATCH, "显式声明与 TTL 不符", "key", "targets[0].type");
        Map<String, Object> payload = e.payload();

        assertEquals(1, payload.size());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) payload.get("error");
        assertEquals("PROFILE_TTL_MISMATCH", body.get("code"));
        assertEquals("显式声明与 TTL 不符", body.get("message"));
        @SuppressWarnings("unchecked")
        Map<String, Object> details = (Map<String, Object>) body.get("details");
        assertEquals("targets[0].type", details.get("key"));
    }

    @Test
    void 无details时不输出details字段() {
        ApiException e = new ApiException(ErrorCode.TARGET_NOT_FOUND, "目标不存在");
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) e.payload().get("error");
        assertEquals("TARGET_NOT_FOUND", body.get("code"));
        assertFalse(body.containsKey("details"));
    }

    @Test
    void 错误码与HTTP状态对应附录B() {
        assertEquals(403, ErrorCode.EDIT_DISABLED.httpStatus());
        assertEquals(409, ErrorCode.STALE_FILE.httpStatus());
        assertEquals(409, ErrorCode.REF_IN_USE.httpStatus());
        assertEquals(409, ErrorCode.ID_CONFLICT.httpStatus());
        assertEquals(422, ErrorCode.EDIT_INVALID.httpStatus());
        assertEquals(422, ErrorCode.TTL_PARSE_FAILED.httpStatus());
        assertEquals(422, ErrorCode.PROFILE_TTL_MISMATCH.httpStatus());
        assertEquals(502, ErrorCode.GIT_FAILED.httpStatus());
        assertEquals(504, ErrorCode.QUERY_TIMEOUT.httpStatus());
        for (ErrorCode c : ErrorCode.values()) {
            assertTrue(c.httpStatus() >= 400 && c.httpStatus() < 600, c.name());
            assertEquals(c.name(), c.code());
        }
    }
}
