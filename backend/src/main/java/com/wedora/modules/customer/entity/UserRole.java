package com.wedora.modules.customer.entity;

/** Account type of a user. Mapped to Spring Security authorities in AuthenticatedUser; see docs/architecture/authorization-and-security.md. */
public enum UserRole {
    ADMIN,
    CUSTOMER
}
