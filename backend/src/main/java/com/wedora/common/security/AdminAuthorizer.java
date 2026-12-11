package com.wedora.common.security;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Decides whether a request to an administrator endpoint ({@code /api/v1/admin/**}) may proceed.
 *
 * <p>Implementations return the authenticated administrator, or throw
 * {@link com.wedora.common.exception.UnauthorizedException} (not authenticated) /
 * {@link com.wedora.common.exception.ForbiddenException} (authenticated, not an administrator).
 * When no implementation is registered, {@link DenyAllAdminAuthorizer} is used, so admin endpoints are
 * unreachable by default. The application registers SecurityContextAdminAuthorizer, which reads the administrator from the session.
 */
@FunctionalInterface
public interface AdminAuthorizer {

    AdminIdentity authorize(HttpServletRequest request);
}
