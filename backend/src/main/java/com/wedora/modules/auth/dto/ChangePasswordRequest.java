package com.wedora.modules.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request to change the logged-in user's own password. It contains no user or tenant identifier: whose password is
 * changed is always decided by the session. Length and strength of the new password are checked by PasswordPolicy.
 */
public record ChangePasswordRequest(
        @NotBlank(message = "Current password is required.")
        @Size(max = 128, message = "Current password must be at most 128 characters.")
        String currentPassword,

        @NotBlank(message = "New password is required.")
        @Size(max = 1024, message = "New password is too long.")
        String newPassword,

        @NotBlank(message = "Password confirmation is required.")
        @Size(max = 1024, message = "Password confirmation is too long.")
        String confirmPassword) {

    /** Never prints passwords. */
    @Override
    public String toString() {
        return "ChangePasswordRequest[currentPassword=****, newPassword=****, confirmPassword=****]";
    }
}
