package com.wedora.common.exception;

/** Thrown when a request conflicts with existing state (for example a duplicate unique value). Mapped to HTTP 409. The message is shown to clients, so it must be safe to expose. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
