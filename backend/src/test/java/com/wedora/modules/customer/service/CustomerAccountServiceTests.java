package com.wedora.modules.customer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wedora.common.exception.ConflictException;
import com.wedora.modules.customer.dto.CreateCustomerRequest;
import com.wedora.modules.customer.dto.CustomerCreationResponse;
import com.wedora.modules.customer.entity.Tenant;
import com.wedora.modules.customer.entity.TenantStatus;
import com.wedora.modules.customer.entity.UserAccount;
import com.wedora.modules.customer.entity.UserRole;
import com.wedora.modules.customer.repository.TenantRepository;
import com.wedora.modules.customer.repository.UserAccountRepository;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

@ExtendWith(MockitoExtension.class)
class CustomerAccountServiceTests {

    private static final UUID ADMIN_ID = UUID.randomUUID();

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private UserAccountRepository userAccountRepository;

    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private CustomerAccountService service;

    @BeforeEach
    void setUp() {
        service = new CustomerAccountService(tenantRepository, userAccountRepository,
                new TemporaryPasswordGenerator(), passwordEncoder);
    }

    /** Simulates what JPA does on save: assigns the generated id and the creation timestamp. */
    private void stubSuccessfulSaves() {
        when(tenantRepository.save(any(Tenant.class))).thenAnswer(invocation -> {
            Tenant tenant = invocation.getArgument(0);
            ReflectionTestUtils.setField(tenant, "id", UUID.randomUUID());
            return tenant;
        });
        when(userAccountRepository.saveAndFlush(any(UserAccount.class))).thenAnswer(invocation -> {
            UserAccount user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(user, "createdAt", Instant.now());
            return user;
        });
    }

    private static CreateCustomerRequest request(String email, String phone) {
        return new CreateCustomerRequest("  Sample Customer  ", email, phone);
    }

    private UserAccount savedUser() {
        ArgumentCaptor<UserAccount> captor = ArgumentCaptor.forClass(UserAccount.class);
        verify(userAccountRepository).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    @Test
    void createsActiveCustomerWithTemporaryPasswordThatMustBeChanged() {
        stubSuccessfulSaves();

        CustomerCreationResponse response = service.createCustomerAccount(
                request("customer@example.com", "+94771234567"), ADMIN_ID);

        UserAccount user = savedUser();
        assertThat(user.getRole()).isEqualTo(UserRole.CUSTOMER);
        assertThat(user.isActive()).isTrue();
        assertThat(user.isMustChangePassword()).isTrue();
        assertThat(user.getTemporaryPasswordIssuedAt()).isNotNull();
        assertThat(user.getFullName()).isEqualTo("Sample Customer");
        assertThat(user.getCreatedBy()).isEqualTo(ADMIN_ID);
        assertThat(user.getTenant().getStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(user.getTenant().getCreatedBy()).isEqualTo(ADMIN_ID);

        assertThat(response.customerId()).isEqualTo(user.getTenant().getId());
        assertThat(response.accountStatus()).isEqualTo("ACTIVE");
        assertThat(response.mustChangePassword()).isTrue();
        assertThat(response.createdAt()).isNotNull();
        assertThat(response.temporaryPassword()).hasSize(TemporaryPasswordGenerator.LENGTH);
    }

    @Test
    void storesOnlyAHashOfTheTemporaryPassword() {
        stubSuccessfulSaves();

        CustomerCreationResponse response = service.createCustomerAccount(
                request("customer@example.com", "+94771234567"), ADMIN_ID);

        String storedHash = savedUser().getPasswordHash();
        assertThat(storedHash).isNotEqualTo(response.temporaryPassword());
        assertThat(storedHash).doesNotContain(response.temporaryPassword());
        assertThat(storedHash).startsWith("{bcrypt}");
        assertThat(passwordEncoder.matches(response.temporaryPassword(), storedHash)).isTrue();
    }

    @Test
    void generatesADifferentPasswordForEveryAccount() {
        stubSuccessfulSaves();

        String first = service.createCustomerAccount(request("a@example.com", "+94771234567"), ADMIN_ID).temporaryPassword();
        String second = service.createCustomerAccount(request("b@example.com", "+94771234568"), ADMIN_ID).temporaryPassword();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void normalisesEmailAndPhoneNumber() {
        stubSuccessfulSaves();

        CustomerCreationResponse response = service.createCustomerAccount(
                request("Customer.Name@Example.COM", "0771234567"), ADMIN_ID);

        assertThat(response.email()).isEqualTo("customer.name@example.com");
        assertThat(response.phoneNumber()).isEqualTo("+94771234567");
        verify(userAccountRepository).existsByEmail("customer.name@example.com");
    }

    @Test
    void keepsInternationalPhoneNumbersUnchanged() {
        assertThat(CustomerAccountService.normalizePhoneNumber("+14155552671")).isEqualTo("+14155552671");
        assertThat(CustomerAccountService.normalizePhoneNumber("0771234567")).isEqualTo("+94771234567");
        assertThat(CustomerAccountService.normalizeEmail("  A@B.Co ")).isEqualTo("a@b.co");
    }

    @Test
    void rejectsDuplicateEmailWithoutCreatingAnything() {
        when(userAccountRepository.existsByEmail("customer@example.com")).thenReturn(true);

        assertThatThrownBy(() -> service.createCustomerAccount(request("Customer@Example.com", "+94771234567"), ADMIN_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage("A customer account with this email already exists.");

        verifyNoInteractions(tenantRepository);
        verify(userAccountRepository, never()).saveAndFlush(any());
    }

    @Test
    void translatesALostDuplicateRaceIntoAConflict() {
        when(tenantRepository.save(any(Tenant.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userAccountRepository.saveAndFlush(any(UserAccount.class))).thenThrow(new DataIntegrityViolationException(
                "could not execute statement",
                new SQLException("ERROR: duplicate key value violates unique constraint \"uq_users__email\"")));

        assertThatThrownBy(() -> service.createCustomerAccount(request("customer@example.com", "+94771234567"), ADMIN_ID))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void doesNotDisguiseOtherIntegrityViolationsAsDuplicates() {
        DataIntegrityViolationException other = new DataIntegrityViolationException("could not execute statement",
                new SQLException("ERROR: new row for relation \"users\" violates check constraint \"ck_users__phone_e164\""));
        when(tenantRepository.save(any(Tenant.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userAccountRepository.saveAndFlush(any(UserAccount.class))).thenThrow(other);

        assertThatThrownBy(() -> service.createCustomerAccount(request("customer@example.com", "+94771234567"), ADMIN_ID))
                .isSameAs(other);
    }

    @Test
    void propagatesRepositoryFailuresWithoutCreatingAccounts() {
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("database unavailable");
        when(userAccountRepository.existsByEmail(any())).thenThrow(failure);

        assertThatThrownBy(() -> service.createCustomerAccount(request("customer@example.com", "+94771234567"), ADMIN_ID))
                .isSameAs(failure);

        verifyNoInteractions(tenantRepository);
    }

    @Test
    void neverLogsThePasswordOrItsHash() {
        stubSuccessfulSaves();
        Logger logger = (Logger) LoggerFactory.getLogger(CustomerAccountService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level previousLevel = logger.getLevel();
        logger.setLevel(Level.TRACE);
        try {
            CustomerCreationResponse response = service.createCustomerAccount(
                    request("customer@example.com", "+94771234567"), ADMIN_ID);

            assertThat(appender.list).isNotEmpty();
            String storedHash = savedUser().getPasswordHash();
            for (ILoggingEvent event : appender.list) {
                String message = event.getFormattedMessage();
                assertThat(message).doesNotContain(response.temporaryPassword());
                assertThat(message).doesNotContain(storedHash);
                assertThat(message).doesNotContain("customer@example.com");
            }
            assertThat(response.toString()).doesNotContain(response.temporaryPassword());
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }
    }

    @Test
    void runsInOneTransaction() throws NoSuchMethodException {
        assertThat(CustomerAccountService.class
                .getMethod("createCustomerAccount", CreateCustomerRequest.class, UUID.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
    }
}
