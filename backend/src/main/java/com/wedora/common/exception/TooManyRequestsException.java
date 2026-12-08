package com.wedora.common.exception;

import java.time.Duration;

/** Thrown when a client exceeds a rate limit. Mapped to HTTP 429 with a {@code Retry-After} header. */
public class TooManyRequestsException extends RuntimeException {

    private final Duration retryAfter;

    public TooManyRequestsException(String message, Duration retryAfter) {
        super(message);
        this.retryAfter = retryAfter;
    }

    public Duration getRetryAfter() {
        return retryAfter;
    }
}
