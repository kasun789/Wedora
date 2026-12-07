package com.wedora.modules.customer.service;

import com.wedora.common.exception.ConflictException;
import com.wedora.modules.customer.dto.CreateCustomerRequest;
import com.wedora.modules.customer.dto.CustomerCreationResponse;
import com.wedora.modules.customer.entity.Tenant;
import com.wedora.modules.customer.entity.UserAccount;
import com.wedora.modules.customer.repository.TenantRepository;
import com.wedora.modules.customer.repository.UserAccountRepository;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Provisions customer accounts on behalf of administrators.
 *
 * <p>One call creates a tenant and its first customer user in a single transaction. The temporary password
 * exists only in memory: it is hashed before persisting and returned in the result, and is never logged.
 * Authorisation (administrator only) is enforced before this service is reached, at the web boundary.
 */
@Service
public class CustomerAccountService {

    /** Name of the unique constraint on {@code users.email}; see V1__create_tenants_and_users.sql. */
    static final String UNIQUE_EMAIL_CONSTRAINT = "uq_users__email";

    private static final String DUPLICATE_EMAIL_MESSAGE = "A customer account with this email already exists.";
    private static final String SRI_LANKA_COUNTRY_CODE = "+94";

    private static final Logger log = LoggerFactory.getLogger(CustomerAccountService.class);

    private final TenantRepository tenantRepository;
    private final UserAccountRepository userAccountRepository;
    private final TemporaryPasswordGenerator passwordGenerator;
    private final PasswordEncoder passwordEncoder;

    public CustomerAccountService(TenantRepository tenantRepository, UserAccountRepository userAccountRepository,
                                  TemporaryPasswordGenerator passwordGenerator, PasswordEncoder passwordEncoder) {
        this.tenantRepository = tenantRepository;
        this.userAccountRepository = userAccountRepository;
        this.passwordGenerator = passwordGenerator;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * Creates an active customer account with a temporary password that must be changed on first login.
     *
     * @param request          validated customer details
     * @param createdByAdminId administrator performing the action; recorded for audit
     * @throws ConflictException if the normalised e-mail address is already registered, including when a
     *                           concurrent request wins the race (the database unique constraint decides)
     */
    @Transactional
    public CustomerCreationResponse createCustomerAccount(CreateCustomerRequest request, UUID createdByAdminId) {
        String fullName = request.fullName().trim();
        String email = normalizeEmail(request.email());
        String phoneNumber = normalizePhoneNumber(request.phoneNumber());

        // Fast path for the common case; the unique constraint below is what actually guarantees uniqueness.
        if (userAccountRepository.existsByEmail(email)) {
            throw new ConflictException(DUPLICATE_EMAIL_MESSAGE);
        }

        String temporaryPassword = passwordGenerator.generate();
        String passwordHash = passwordEncoder.encode(temporaryPassword);

        try {
            Tenant tenant = tenantRepository.save(Tenant.newActive(createdByAdminId));
            UserAccount user = userAccountRepository.saveAndFlush(UserAccount.newCustomer(
                    tenant, fullName, email, phoneNumber, passwordHash, createdByAdminId, Instant.now()));

            // Audit event. Deliberately contains identifiers only: no name, e-mail, phone or credentials.
            log.info("Customer account created [customerId={}, userId={}, createdBy={}]",
                    tenant.getId(), user.getId(), createdByAdminId);

            return new CustomerCreationResponse(tenant.getId(), user.getFullName(), user.getEmail(),
                    user.getPhoneNumber(), tenant.getStatus().name(), user.isMustChangePassword(),
                    temporaryPassword, user.getCreatedAt());
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicateEmail(ex)) {
                throw new ConflictException(DUPLICATE_EMAIL_MESSAGE);
            }
            throw ex;
        }
    }

    /** E-mail addresses are compared case-insensitively: trimmed and lower-cased with a locale-independent rule. */
    static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    /** Stores E.164. Sri Lankan national numbers ({@code 0771234567}) become {@code +94771234567}. */
    static String normalizePhoneNumber(String phoneNumber) {
        String trimmed = phoneNumber.trim();
        return trimmed.startsWith("0") ? SRI_LANKA_COUNTRY_CODE + trimmed.substring(1) : trimmed;
    }

    private static boolean isDuplicateEmail(DataIntegrityViolationException ex) {
        String message = ex.getMostSpecificCause().getMessage();
        return message != null && message.contains(UNIQUE_EMAIL_CONSTRAINT);
    }
}
