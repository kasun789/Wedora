package com.wedora.common.exception;

/** Thrown when an authenticated caller lacks permission. Mapped to HTTP 403. The message is shown to clients, so it must be safe to expose. */
public class ForbiddenException extends RuntimeException {

    public ForbiddenException(String message) {
        super(message);
    }
}
