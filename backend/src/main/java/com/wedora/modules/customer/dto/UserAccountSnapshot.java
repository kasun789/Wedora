package com.wedora.modules.customer.dto;

import com.wedora.modules.customer.entity.TenantStatus;
import com.wedora.modules.customer.entity.UserRole;
import java.util.UUID;

/**
 * Read-only view of a user account that other modules (authentication) may use instead of the JPA entity.
 * {@code tenantId} and {@code tenantStatus} are null for users that belong to no tenant (administrators).
 */
public record UserAccountSnapshot(
        UUID userId,
        UUID tenantId,
        String email,
        String fullName,
        String passwordHash,
        UserRole role,
        boolean active,
        TenantStatus tenantStatus,
        boolean mustChangePassword) {

    /** A customer user that is active, belongs to a tenant, and whose tenant is active. */
    public boolean isEligibleCustomer() {
        return active && role == UserRole.CUSTOMER && tenantId != null && tenantStatus == TenantStatus.ACTIVE;
    }

    /** An active administrator. Administrators never belong to a tenant. */
    public boolean isEligibleAdministrator() {
        return active && role == UserRole.ADMIN && tenantId == null;
    }

    /** Whether this account may authenticate at all. */
    public boolean isEligible() {
        return isEligibleCustomer() || isEligibleAdministrator();
    }

    /** Omits the password hash so that logging a snapshot cannot leak it. */
    @Override
    public String toString() {
        return "UserAccountSnapshot[userId=" + userId + ", tenantId=" + tenantId + ", role=" + role
                + ", active=" + active + ", tenantStatus=" + tenantStatus + ", mustChangePassword=" + mustChangePassword + "]";
    }
}
