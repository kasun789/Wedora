package com.wedora.modules.auth.dto;

/** CSRF token the client must send in {@code headerName} with every state-changing request. */
public record CsrfTokenResponse(String headerName, String token) {
}
