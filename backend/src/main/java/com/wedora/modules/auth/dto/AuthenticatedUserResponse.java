package com.wedora.modules.auth.dto;

import com.wedora.modules.auth.security.AuthenticatedUser;
import java.util.UUID;

/**
 * Safe account information of the authenticated user. Contains no credentials. {@code customerId} is the user's own
 * tenant, derived from the authenticated account and never from the request; it is null for administrators.
 *
 * @param mustChangePassword when true the session is restricted to the password-change workflow
 */
public record AuthenticatedUserResponse(
        UUID userId,
        UUID customerId,
        String email,
        String fullName,
        String accountStatus,
        boolean mustChangePassword,
        String role) {

    public static AuthenticatedUserResponse from(AuthenticatedUser user) {
        // Only eligible (active) accounts can hold a session, so the status is always ACTIVE here.
        return new AuthenticatedUserResponse(user.getUserId(), user.getTenantId(), user.getEmail(), user.getFullName(),
                "ACTIVE", user.isMustChangePassword(), user.getRole().name());
    }
}
