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
}
