package com.eventticketing.common.exception;

import java.time.Instant;
import java.util.List;

/**
 * Uniform error payload returned to clients.
 */
public record ApiError(
        Instant timestamp,
        int status,
        String error,
        String message,
        String path,
        List<FieldViolation> fieldErrors,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String code
) {
    public ApiError(Instant timestamp, int status, String error, String message, String path,
                    List<FieldViolation> fieldErrors) {
        this(timestamp, status, error, message, path, fieldErrors, null);
    }

    public record FieldViolation(String field, String message) {
    }
}
