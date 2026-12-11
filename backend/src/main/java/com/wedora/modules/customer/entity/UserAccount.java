package com.wedora.modules.customer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * A person who can log in. Customer users belong to one {@link Tenant}; administrators (a later ticket) have none.
 * Only the password hash is stored. There is deliberately no {@code toString()} so credentials cannot leak into logs.
 */
@Entity
@Table(name = "users")
public class UserAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tenant_id", updatable = false)
    private Tenant tenant;

    /** Never updated through JPA: roles and tenant membership change only through controlled operations. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private UserRole role;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    /** Normalised (trimmed, lower-case) login identifier. */
    @Column(nullable = false)
    private String email;

    /** E.164 format, e.g. +94771234567. */
    @Column(name = "phone_number")
    private String phoneNumber;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword;

    @Column(name = "temporary_password_issued_at")
    private Instant temporaryPasswordIssuedAt;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "password_changed_at")
    private Instant passwordChangedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    protected UserAccount() {
        // required by JPA
    }

    /** Creates the initial customer user of a tenant, holding a temporary password that must be changed on first login. */
    public static UserAccount newCustomer(Tenant tenant, String fullName, String email, String phoneNumber,
                                          String temporaryPasswordHash, UUID createdBy, Instant temporaryPasswordIssuedAt) {
        UserAccount user = new UserAccount();
        user.tenant = tenant;
        user.role = UserRole.CUSTOMER;
        user.fullName = fullName;
        user.email = email;
        user.phoneNumber = phoneNumber;
        user.passwordHash = temporaryPasswordHash;
        user.mustChangePassword = true;
        user.temporaryPasswordIssuedAt = temporaryPasswordIssuedAt;
        user.active = true;
        user.createdBy = createdBy;
        return user;
    }

    public UUID getId() {
        return id;
    }

    public Tenant getTenant() {
        return tenant;
    }

    public UserRole getRole() {
        return role;
    }

    public String getFullName() {
        return fullName;
    }

    public String getEmail() {
        return email;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public boolean isMustChangePassword() {
        return mustChangePassword;
    }

    public Instant getTemporaryPasswordIssuedAt() {
        return temporaryPasswordIssuedAt;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public Instant getPasswordChangedAt() {
        return passwordChangedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }
}
