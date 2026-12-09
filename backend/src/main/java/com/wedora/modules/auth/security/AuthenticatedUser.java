package com.wedora.modules.auth.security;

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
 * Carries the identity and tenant of the logged-in customer; controllers read it from the context and never from
 * request parameters. The password hash exists only until authentication completes and is erased afterwards.
 *
 * <p>Authorities: {@code ROLE_CUSTOMER} for normal accounts; accounts still holding a temporary password get only
 * {@link #PASSWORD_CHANGE_REQUIRED}, which grants no access to ordinary customer functionality.
 */
public final class AuthenticatedUser implements UserDetails, CredentialsContainer {

    private static final long serialVersionUID = 1L;

    public static final String ROLE_CUSTOMER = "ROLE_CUSTOMER";
    public static final String PASSWORD_CHANGE_REQUIRED = "PASSWORD_CHANGE_REQUIRED";

    private final UUID userId;
    private final UUID tenantId;
    private final String email;
    private final String fullName;
    private final boolean enabled;
    private final boolean mustChangePassword;
    private String passwordHash;

    public AuthenticatedUser(UUID userId, UUID tenantId, String email, String fullName, String passwordHash,
                             boolean enabled, boolean mustChangePassword) {
        this.userId = userId;
        this.tenantId = tenantId;
        this.email = email;
        this.fullName = fullName;
        this.passwordHash = passwordHash;
        this.enabled = enabled;
        this.mustChangePassword = mustChangePassword;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getTenantId() {
        return tenantId;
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
        return new AuthenticatedUser(userId, tenantId, email, fullName, null, enabled, false);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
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
        return "AuthenticatedUser[userId=" + userId + ", tenantId=" + tenantId + ", mustChangePassword=" + mustChangePassword + "]";
    }
}
