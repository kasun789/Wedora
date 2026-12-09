package com.wedora.common.exception;

import com.wedora.common.api.ApiFieldError;
import java.util.List;

/**
 * Thrown by services when a request breaks a rule that Bean Validation cannot express (for example a wrong current
 * password). Mapped to the same HTTP 400 "Validation Failed" problem detail, with the field list, as annotation-based
 * validation. Messages are shown to clients and must never contain secrets.
 */
public class RequestValidationException extends RuntimeException {

    private final List<ApiFieldError> errors;

    public RequestValidationException(List<ApiFieldError> errors) {
        super("Request validation failed");
        this.errors = List.copyOf(errors);
    }

    public RequestValidationException(String field, String message) {
        this(List.of(new ApiFieldError(field, message)));
    }

    public List<ApiFieldError> getErrors() {
        return errors;
    }
}
