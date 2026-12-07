package com.wedora.common.exception;

/** Thrown when a request is not authenticated. Mapped to HTTP 401. The message is shown to clients, so it must be safe to expose. */
public class UnauthorizedException extends RuntimeException {

    public UnauthorizedException(String message) {
        super(message);
    }
}
