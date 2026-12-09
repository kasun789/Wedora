package com.wedora.modules.customer.repository;

import com.wedora.modules.customer.entity.UserAccount;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {

    /** @param email an already normalised e-mail address */
    boolean existsByEmail(String email);

    /** Loads the user together with its tenant, because lazy loading is not available outside a transaction. */
    @EntityGraph(attributePaths = "tenant")
    Optional<UserAccount> findByEmail(String email);

    @Modifying
    @Query("update UserAccount u set u.lastLoginAt = :at where u.id = :id")
    int updateLastLoginAt(@Param("id") UUID id, @Param("at") Instant at);

    /**
     * Replaces the password only if the stored hash is still {@code expectedHash} (compare-and-set), so a concurrent
     * change cannot be silently overwritten. Also clears the first-login requirement and the temporary-password marker.
     *
     * @return 1 when changed, 0 when the stored hash no longer matched
     */
    @Modifying
    @Query("update UserAccount u set u.passwordHash = :newHash, u.mustChangePassword = false, "
            + "u.passwordChangedAt = :at, u.temporaryPasswordIssuedAt = null "
            + "where u.id = :id and u.passwordHash = :expectedHash")
    int changePassword(@Param("id") UUID id, @Param("expectedHash") String expectedHash,
                       @Param("newHash") String newHash, @Param("at") Instant at);
}
