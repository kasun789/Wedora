package com.wedora.common.security;

import com.wedora.common.exception.UnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Deny-by-default boundary: no authentication mechanism exists yet, so nobody is an administrator.
 * This is intentionally not a bypass or a development shortcut; it rejects every request.
 */
public class DenyAllAdminAuthorizer implements AdminAuthorizer {

    @Override
    public AdminIdentity authorize(HttpServletRequest request) {
        throw new UnauthorizedException("Authentication is required.");
    }
}
