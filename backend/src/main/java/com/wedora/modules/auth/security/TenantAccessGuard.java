package com.wedora.modules.auth.security;

import com.wedora.common.exception.ForbiddenException;
import com.wedora.common.exception.ResourceNotFoundException;
import com.wedora.common.exception.UnauthorizedException;
import java.util.UUID;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * The one place where "which tenant is the caller?" and "does this resource belong to the caller?" are answered for
 * customer-owned data. The tenant always comes from the server-side security context; nothing the client sends
 * (path ids, query parameters, headers, bodies) can change it.
 *
 * <p>Usage in tenant-owned modules: prefer lookups that include the tenant, such as
 * {@code repository.findByIdAndTenantId(id, guard.currentTenantId())}; use
 * {@link #requireOwnedByCurrentTenant(UUID, String)} when a resource was loaded by id alone.
 *
 * <p>Disclosure policy: a resource of another tenant is reported exactly like a missing one (404), so its existence is
 * not revealed. Missing authentication is 401; an authenticated user without a tenant (an administrator) is 403.
 */
@Component
public class TenantAccessGuard {

    /** @return the tenant of the authenticated customer */
    public UUID currentTenantId() {
        UUID tenantId = currentUser().getTenantId();
        if (tenantId == null) {
            throw new ForbiddenException("This operation requires a customer account.");
        }
        return tenantId;
    }

    /**
     * @param resourceTenantId tenant that owns the loaded resource
     * @param resourceName     used for the not-found message, e.g. "Wedding"
     * @throws ResourceNotFoundException when the resource belongs to another tenant
     */
    public void requireOwnedByCurrentTenant(UUID resourceTenantId, String resourceName) {
        if (!currentTenantId().equals(resourceTenantId)) {
            throw new ResourceNotFoundException(resourceName + " not found.");
        }
    }

    private static AuthenticatedUser currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken
                || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new UnauthorizedException("Authentication is required.");
        }
        return user;
    }
}
