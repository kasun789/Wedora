package com.wedora.modules.auth.security;

import com.wedora.common.exception.ForbiddenException;
import com.wedora.common.exception.UnauthorizedException;
import com.wedora.common.security.AdminAuthorizer;
import com.wedora.common.security.AdminIdentity;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Identifies the administrator behind an admin request from the server-side security context. This is the second
 * layer behind the {@code hasRole("ADMIN")} rule in SecurityConfig: it never trusts headers, parameters or bodies, and
 * it still denies everything when no administrator is authenticated.
 */
@Component
public class SecurityContextAdminAuthorizer implements AdminAuthorizer {

    @Override
    public AdminIdentity authorize(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken) {
            throw new UnauthorizedException("Authentication is required.");
        }
        boolean isAdmin = authentication.getAuthorities().stream()
                .anyMatch(authority -> AuthenticatedUser.ROLE_ADMIN.equals(authority.getAuthority()));
        if (!isAdmin || !(authentication.getPrincipal() instanceof AuthenticatedUser admin)) {
            throw new ForbiddenException("Administrator access is required.");
        }
        return new AdminIdentity(admin.getUserId());
    }
}
