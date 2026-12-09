package com.wedora.modules.auth.service;

import com.wedora.common.api.ApiFieldError;
import com.wedora.common.exception.ConflictException;
import com.wedora.common.exception.RequestValidationException;
import com.wedora.common.exception.UnauthorizedException;
import com.wedora.modules.auth.dto.ChangePasswordRequest;
import com.wedora.modules.auth.security.AuthenticatedUser;
import com.wedora.modules.auth.security.PasswordPolicy;
import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.service.UserAccountDirectory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Changes the password of the authenticated customer, including the mandatory first-login change.
 *
 * <p>Whose password changes is decided by the caller passed in from the security context, never by the request.
 * The current password is verified with the application's {@link PasswordEncoder}; wrong attempts count towards the
 * login throttle, because a stolen session must not be usable to guess the current password. The stored hash is
 * replaced with a compare-and-set, so the password that was verified is exactly the one that gets replaced.
 */
@Service
public class PasswordChangeService {

    private static final Logger log = LoggerFactory.getLogger(PasswordChangeService.class);

    private final UserAccountDirectory userAccountDirectory;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final LoginThrottle loginThrottle;

    public PasswordChangeService(UserAccountDirectory userAccountDirectory, PasswordEncoder passwordEncoder,
                                 PasswordPolicy passwordPolicy, LoginThrottle loginThrottle) {
        this.userAccountDirectory = userAccountDirectory;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.loginThrottle = loginThrottle;
    }

    /**
     * @param caller        the authenticated user, taken from the security context
     * @param clientAddress network address of the caller, used only for throttling
     * @return the caller with the first-login restriction lifted; the web layer stores it as the new authentication
     * @throws RequestValidationException  new password breaks the policy or does not match its confirmation, the
     *                                     current password is wrong, or the new password equals the current one
     * @throws UnauthorizedException       the account no longer exists or is no longer eligible
     * @throws ConflictException           the password was changed concurrently
     * @throws com.wedora.common.exception.TooManyRequestsException after too many wrong current passwords
     */
    @Transactional
    public AuthenticatedUser changePassword(AuthenticatedUser caller, ChangePasswordRequest request, String clientAddress) {
        loginThrottle.checkAllowed(caller.getEmail(), clientAddress);

        List<ApiFieldError> errors = new ArrayList<>();
        passwordPolicy.validate(request.newPassword())
                .forEach(message -> errors.add(new ApiFieldError("newPassword", message)));
        if (!request.newPassword().equals(request.confirmPassword())) {
            errors.add(new ApiFieldError("confirmPassword", "Password confirmation does not match the new password."));
        }
        if (!errors.isEmpty()) {
            throw new RequestValidationException(errors);
        }

        UserAccountSnapshot account = userAccountDirectory.findById(caller.getUserId())
                .filter(UserAccountSnapshot::isEligibleCustomer)
                .orElseThrow(() -> new UnauthorizedException("Authentication is required."));

        if (!passwordEncoder.matches(request.currentPassword(), account.passwordHash())) {
            loginThrottle.recordFailure(caller.getEmail(), clientAddress);
            log.info("Password change rejected [userId={}, reason=WRONG_CURRENT_PASSWORD]", caller.getUserId());
            throw new RequestValidationException("currentPassword", "Current password is incorrect.");
        }
        if (passwordEncoder.matches(request.newPassword(), account.passwordHash())) {
            throw new RequestValidationException("newPassword", "New password must be different from the current password.");
        }

        String newHash = passwordEncoder.encode(request.newPassword());
        if (!userAccountDirectory.changePassword(account.userId(), account.passwordHash(), newHash, Instant.now())) {
            throw new ConflictException("The password was changed by another request. Please try again.");
        }

        log.info("Password changed [userId={}, customerId={}, wasTemporary={}]",
                account.userId(), account.tenantId(), account.mustChangePassword());
        return caller.withPasswordChangeCompleted();
    }
}
