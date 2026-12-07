package com.wedora.modules.customer.repository;

import com.wedora.modules.customer.entity.UserAccount;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {

    /** @param email an already normalised e-mail address */
    boolean existsByEmail(String email);
}
