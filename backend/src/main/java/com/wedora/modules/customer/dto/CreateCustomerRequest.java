package com.wedora.modules.customer.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Administrator request to create a customer account. Contains no tenant identifier on purpose:
 * the tenant is always created by the server.
 *
 * @param fullName    customer's full name
 * @param email       login identifier; case-insensitive, stored lower-case
 * @param phoneNumber international format ({@code +94771234567}) or Sri Lankan national format ({@code 0771234567})
 */
public record CreateCustomerRequest(
        @NotBlank(message = "Full name is required.")
        @Size(max = 100, message = "Full name must be at most 100 characters.")
        String fullName,

        @NotBlank(message = "Email is required.")
        @Size(max = 254, message = "Email must be at most 254 characters.")
        @Email(regexp = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", message = "Email must be valid.")
        String email,

        @NotBlank(message = "Phone number is required.")
        @Pattern(regexp = "^(\\+[1-9][0-9]{7,14}|0[1-9][0-9]{8})$",
                message = "Phone number must be in international format (+94771234567) or Sri Lankan national format (0771234567).")
        String phoneNumber) {
}
