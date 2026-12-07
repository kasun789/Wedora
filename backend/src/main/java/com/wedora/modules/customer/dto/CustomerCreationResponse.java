package com.wedora.modules.customer.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Result of creating a customer account. {@code temporaryPassword} appears here and nowhere else: it is not stored
 * and cannot be retrieved again. The administrator hands it to the customer, who must change it on first login.
 *
 * @param customerId         identifier of the customer account (tenant)
 * @param accountStatus      initial account status, {@code ACTIVE}
 * @param mustChangePassword always {@code true} for a new account
 */
public record CustomerCreationResponse(
        UUID customerId,
        String fullName,
        String email,
        String phoneNumber,
        String accountStatus,
        boolean mustChangePassword,
        String temporaryPassword,
        Instant createdAt) {

    /** Omits the password so that accidentally logging this object cannot leak it. */
    @Override
    public String toString() {
        return "CustomerCreationResponse[customerId=" + customerId + ", accountStatus=" + accountStatus
                + ", mustChangePassword=" + mustChangePassword + ", createdAt=" + createdAt + "]";
    }
}
