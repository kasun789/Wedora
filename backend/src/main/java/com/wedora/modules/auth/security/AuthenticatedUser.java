package com.wedora.modules.auth.security;

import com.wedora.modules.customer.entity.UserRole;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * The authenticated principal stored in the security context (and therefore in the HTTP session).
 * Carries the identity, role and tenant of the logged-in user; controllers and services read it from the context and
 * never from request parameters. The password hash exists only until authentication completes and is erased afterwards.
 *
 * <p>Authorities (exactly one per principal):
 * <ul>
 *   <li>{@link #ROLE_ADMIN} for administrators. They have no tenant and are not subject to the customer first-login
 *       restriction (their credentials are set by operations, not generated temporary passwords);</li>
 *   <li>{@link #ROLE_CUSTOMER} for customers;</li>
 *   <li>{@link #PASSWORD_CHANGE_REQUIRED} for customers still holding a temporary password. It grants no access to
 *       ordinary customer functionality.</li>
 * </ul>
 */
public final class AuthenticatedUser implements UserDetails, CredentialsContainer {

    private static final long serialVersionUID = 2L;

    public static final String ROLE_ADMIN = "ROLE_ADMIN";
    public static final String ROLE_CUSTOMER = "ROLE_CUSTOMER";
    public static final String PASSWORD_CHANGE_REQUIRED = "PASSWORD_CHANGE_REQUIRED";

    private final UUID userId;
    private final UUID tenantId;
    private final UserRole role;
    private final String email;
    private final String fullName;
    private final boolean enabled;
    private final boolean mustChangePassword;
    private String passwordHash;

    public AuthenticatedUser(UUID userId, UUID tenantId, UserRole role, String email, String fullName,
                             String passwordHash, boolean enabled, boolean mustChangePassword) {
        this.userId = userId;
        this.tenantId = tenantId;
        this.role = role;
        this.email = email;
        this.fullName = fullName;
        this.passwordHash = passwordHash;
        this.enabled = enabled;
        this.mustChangePassword = mustChangePassword;
    }

    /** Convenience for customer principals. */
    public AuthenticatedUser(UUID userId, UUID tenantId, String email, String fullName, String passwordHash,
                             boolean enabled, boolean mustChangePassword) {
        this(userId, tenantId, UserRole.CUSTOMER, email, fullName, passwordHash, enabled, mustChangePassword);
    }

    public UUID getUserId() {
        return userId;
    }

    /** The user's tenant; null for administrators. */
    public UUID getTenantId() {
        return tenantId;
    }

    public UserRole getRole() {
        return role;
    }

    public String getEmail() {
        return email;
    }

    public String getFullName() {
        return fullName;
    }

    public boolean isMustChangePassword() {
        return mustChangePassword;
    }

    /** The same user after the first-login password change: the restriction is lifted and no hash is held. */
    public AuthenticatedUser withPasswordChangeCompleted() {
        return new AuthenticatedUser(userId, tenantId, role, email, fullName, null, enabled, false);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        if (role == UserRole.ADMIN) {
            return List.of(new SimpleGrantedAuthority(ROLE_ADMIN));
        }
        return List.of(new SimpleGrantedAuthority(mustChangePassword ? PASSWORD_CHANGE_REQUIRED : ROLE_CUSTOMER));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public void eraseCredentials() {
        this.passwordHash = null;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof AuthenticatedUser that && userId.equals(that.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId);
    }

    @Override
    public String toString() {
        return "AuthenticatedUser[userId=" + userId + ", role=" + role + ", tenantId=" + tenantId
                + ", mustChangePassword=" + mustChangePassword + "]";
    }
}
