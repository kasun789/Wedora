package com.wedora.modules.customer.service;

import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.entity.Tenant;
import com.wedora.modules.customer.entity.UserAccount;
import com.wedora.modules.customer.repository.UserAccountRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public API of the customer module for user lookups. Other modules must use this, never the repositories. */
@Service
public class UserAccountDirectory {

    private final UserAccountRepository userAccountRepository;

    public UserAccountDirectory(UserAccountRepository userAccountRepository) {
        this.userAccountRepository = userAccountRepository;
    }

    /** @param normalizedEmail e-mail already normalised with {@link EmailAddresses#normalize(String)} */
    @Transactional(readOnly = true)
    public Optional<UserAccountSnapshot> findByEmail(String normalizedEmail) {
        return userAccountRepository.findByEmail(normalizedEmail).map(UserAccountDirectory::toSnapshot);
    }

    @Transactional(readOnly = true)
    public Optional<UserAccountSnapshot> findById(UUID userId) {
        return userAccountRepository.findById(userId).map(UserAccountDirectory::toSnapshot);
    }

    /**
     * Stores a new password hash, clears the first-login requirement and records the change time.
     *
     * @param expectedHash the hash that was verified; the change is applied only if it is still the stored one
     * @return false if the stored hash changed in the meantime (nothing was updated)
     */
    @Transactional
    public boolean changePassword(UUID userId, String expectedHash, String newHash, Instant at) {
        return userAccountRepository.changePassword(userId, expectedHash, newHash, at) == 1;
    }

    @Transactional
    public void recordSuccessfulLogin(UUID userId, Instant at) {
        userAccountRepository.updateLastLoginAt(userId, at);
    }

    private static UserAccountSnapshot toSnapshot(UserAccount user) {
        Tenant tenant = user.getTenant();
        return new UserAccountSnapshot(user.getId(), tenant == null ? null : tenant.getId(), user.getEmail(),
                user.getFullName(), user.getPasswordHash(), user.getRole(), user.isActive(),
                tenant == null ? null : tenant.getStatus(), user.isMustChangePassword());
    }
}
