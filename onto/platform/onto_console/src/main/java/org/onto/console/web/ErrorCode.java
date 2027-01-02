package org.onto.console.web;

/**
 * 统一错误码（设计附录 B）。禁止裸 500：例外情况统一落到 INTERNAL 兜底。
 */
public enum ErrorCode {
    BAD_REQUEST(400, "BAD_REQUEST"),
    PROFILE_INVALID(400, "PROFILE_INVALID"),
    EDIT_DISABLED(403, "EDIT_DISABLED"),
    RESOURCE_NOT_FOUND(404, "RESOURCE_NOT_FOUND"),
    TARGET_NOT_FOUND(404, "TARGET_NOT_FOUND"),
    STALE_FILE(409, "STALE_FILE"),
    REF_IN_USE(409, "REF_IN_USE"),
    ID_CONFLICT(409, "ID_CONFLICT"),
    BUSY(409, "BUSY"),
    EDIT_INVALID(422, "EDIT_INVALID"),
    TTL_PARSE_FAILED(422, "TTL_PARSE_FAILED"),
    PROFILE_TTL_MISMATCH(422, "PROFILE_TTL_MISMATCH"),
    PATCH_ANCHOR_MISSING(422, "PATCH_ANCHOR_MISSING"),
    GIT_FAILED(502, "GIT_FAILED"),
    QUERY_TIMEOUT(504, "QUERY_TIMEOUT"),
    INTERNAL(500, "INTERNAL");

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
}
