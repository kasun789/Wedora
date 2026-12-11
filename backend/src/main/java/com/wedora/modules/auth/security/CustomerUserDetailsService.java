package com.wedora.modules.auth.security;

import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.entity.UserRole;
import com.wedora.modules.customer.service.UserAccountDirectory;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/**
 * Loads accounts (customers and administrators) by normalised e-mail address. Eligibility is defined once, in
 * {@link UserAccountSnapshot#isEligible()}; it is evaluated into {@code enabled} and checked by the authentication provider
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
        // The temporary-password restriction is a customer rule; administrators are never put in the restricted state.
        boolean restricted = account.role() == UserRole.CUSTOMER && account.mustChangePassword();
        return new AuthenticatedUser(account.userId(), account.tenantId(), account.role(), account.email(),
                account.fullName(), account.passwordHash(), account.isEligible(), restricted);
    }
}
