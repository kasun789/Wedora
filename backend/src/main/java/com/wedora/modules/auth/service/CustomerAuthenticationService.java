package com.wedora.modules.auth.service;

import com.wedora.common.exception.UnauthorizedException;
import com.wedora.modules.auth.security.AuthenticatedUser;
import com.wedora.modules.customer.service.EmailAddresses;
import com.wedora.modules.customer.service.UserAccountDirectory;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;

/**
 * Authenticates customers by e-mail and password. Every credential or eligibility problem (unknown account, wrong
 * password, inactive user, suspended tenant, non-customer account) produces the same {@link UnauthorizedException},
 * so callers cannot tell which one occurred. Establishing the HTTP session is the web layer's job.
 */
@Service
public class CustomerAuthenticationService {

    static final String GENERIC_FAILURE_MESSAGE = "Invalid email or password.";

    private static final Logger log = LoggerFactory.getLogger(CustomerAuthenticationService.class);

    private final AuthenticationManager authenticationManager;
    private final UserAccountDirectory userAccountDirectory;
    private final LoginThrottle loginThrottle;

    public CustomerAuthenticationService(AuthenticationManager authenticationManager,
                                         UserAccountDirectory userAccountDirectory, LoginThrottle loginThrottle) {
        this.authenticationManager = authenticationManager;
        this.userAccountDirectory = userAccountDirectory;
        this.loginThrottle = loginThrottle;
    }

    /**
     * @param clientAddress network address of the caller, used only for throttling
     * @return the authenticated token whose principal is an {@link AuthenticatedUser} (password already erased)
     * @throws UnauthorizedException                                          for any invalid credentials or ineligible account
     * @throws com.wedora.common.exception.TooManyRequestsException           when too many recent failures exist
     */
    public Authentication authenticate(String email, String password, String clientAddress) {
        String normalizedEmail = EmailAddresses.normalize(email);
        loginThrottle.checkAllowed(normalizedEmail, clientAddress);

        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(normalizedEmail, password));
        } catch (AuthenticationServiceException ex) {
            // Infrastructure problem (for example the database is down), not bad credentials: let it surface as a 500.
            throw ex;
        } catch (AuthenticationException ex) {
            loginThrottle.recordFailure(normalizedEmail, clientAddress);
            log.info("Authentication failed [reason={}]", ex.getClass().getSimpleName());
            throw new UnauthorizedException(GENERIC_FAILURE_MESSAGE);
        }

        AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
        loginThrottle.recordSuccess(normalizedEmail, clientAddress);
        userAccountDirectory.recordSuccessfulLogin(user.getUserId(), Instant.now());
        log.info("Customer authenticated [userId={}, customerId={}, mustChangePassword={}]",
                user.getUserId(), user.getTenantId(), user.isMustChangePassword());
        return authentication;
    }
}
