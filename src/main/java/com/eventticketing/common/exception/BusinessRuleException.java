package com.eventticketing.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a request is well-formed but violates a business rule. Maps to HTTP 422.
 */
public class BusinessRuleException extends ApiException {

    private final String code;

    public BusinessRuleException(String message) {
        this(null, message);
    }

    public BusinessRuleException(String code, String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
