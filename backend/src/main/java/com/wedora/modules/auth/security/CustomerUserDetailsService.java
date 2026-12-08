package com.wedora.modules.auth.security;

import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.entity.TenantStatus;
import com.wedora.modules.customer.entity.UserRole;
import com.wedora.modules.customer.service.UserAccountDirectory;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/**
 * Loads customer accounts by (normalised) e-mail address. Only customer users that belong to a tenant can ever be
 * eligible; the account state is evaluated into {@code enabled} and checked by the authentication provider
 * <em>after</em> the password, so responses and timing do not reveal why a login failed.
 */
@Service
public class CustomerUserDetailsService implements UserDetailsService {

    private final UserAccountDirectory userAccountDirectory;

    public CustomerUserDetailsService(UserAccountDirectory userAccountDirectory) {
        this.userAccountDirectory = userAccountDirectory;
    }

    @Override
    public UserDetails loadUserByUsername(String email) {
        UserAccountSnapshot account = userAccountDirectory.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("Unknown account"));
        return new AuthenticatedUser(account.userId(), account.tenantId(), account.email(), account.fullName(),
                account.passwordHash(), isEligible(account), account.mustChangePassword());
    }

    private static boolean isEligible(UserAccountSnapshot account) {
        return account.active()
                && account.role() == UserRole.CUSTOMER
                && account.tenantId() != null
                && account.tenantStatus() == TenantStatus.ACTIVE;
    }
}
