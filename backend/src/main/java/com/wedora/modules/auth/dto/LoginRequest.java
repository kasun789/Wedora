package com.wedora.modules.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Login credentials. No format validation on the e-mail on purpose: a malformed address simply fails to authenticate,
 * exactly like an unknown one. The password length is capped to bound hashing work.
 */
public record LoginRequest(
        @NotBlank(message = "Email is required.")
        @Size(max = 254, message = "Email must be at most 254 characters.")
        String email,

        @NotBlank(message = "Password is required.")
        @Size(max = 128, message = "Password must be at most 128 characters.")
        String password) {

    /** Never prints the password. */
    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", password=****]";
    }
}
