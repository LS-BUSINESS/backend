package com.shop.common;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Map;

/**
 * Uniform JSON error body:
 * { "status": 422, "code": "VALIDATION_ERROR", "message": "...", "path": "/api/...", "timestamp": "...", "details": {...} }
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ErrorResponse(
        int status,
        String code,
        String message,
        String path,
        Instant timestamp,
        Map<String, Object> details
) {
    public static ErrorResponse of(int status, String code, String message, String path, Map<String, Object> details) {
        return new ErrorResponse(status, code, message, path, Instant.now(), details);
    }
}
