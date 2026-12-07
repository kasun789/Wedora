package com.wedora.common.api;

/** One invalid request field, listed in the {@code errors} member of a validation problem response. */
public record ApiFieldError(String field, String message) {
}
