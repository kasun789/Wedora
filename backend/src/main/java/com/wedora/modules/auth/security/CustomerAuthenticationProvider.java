package com.wedora.modules.auth.security;

import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authentication.AccountStatusUserDetailsChecker;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Verifies the password with the application's {@link PasswordEncoder} and only then checks the account state.
 * Checking the state before the password would make ineligible accounts answer faster than others
 * (no hashing) and so reveal that they exist.
 */
public class CustomerAuthenticationProvider extends DaoAuthenticationProvider {

    public CustomerAuthenticationProvider(UserDetailsService userDetailsService, PasswordEncoder passwordEncoder) {
        setUserDetailsService(userDetailsService);
        setPasswordEncoder(passwordEncoder);
        setPreAuthenticationChecks(user -> { });
        setPostAuthenticationChecks(new AccountStatusUserDetailsChecker());
    }
}
