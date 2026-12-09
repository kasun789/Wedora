package com.wedora.modules.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wedora.common.api.ApiFieldError;
import com.wedora.common.exception.ConflictException;
import com.wedora.common.exception.RequestValidationException;
import com.wedora.common.exception.TooManyRequestsException;
import com.wedora.common.exception.UnauthorizedException;
import com.wedora.modules.auth.dto.ChangePasswordRequest;
import com.wedora.modules.auth.security.AuthenticatedUser;
import com.wedora.modules.auth.security.LoginThrottleProperties;
import com.wedora.modules.auth.security.PasswordPolicy;
import com.wedora.modules.auth.security.PasswordPolicyProperties;
import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.entity.TenantStatus;
import com.wedora.modules.customer.entity.UserRole;
import com.wedora.modules.customer.service.UserAccountDirectory;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class PasswordChangeServiceTests {

    private static final String CURRENT = "Temp-Passw0rd-123";
    private static final String NEW = "Brand-New-Passw0rd-456";
    private static final String CLIENT = "10.0.0.1";

    @Mock
    private UserAccountDirectory directory;

    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private final UUID userId = UUID.randomUUID();
    private final UUID tenantId = UUID.randomUUID();
    private String currentHash;
    private PasswordChangeService service;
    private AuthenticatedUser caller;

    @BeforeEach
    void setUp() {
        currentHash = passwordEncoder.encode(CURRENT);
        service = new PasswordChangeService(directory, passwordEncoder,
                new PasswordPolicy(new PasswordPolicyProperties(12, 128, 72, true)),
                new LoginThrottle(new LoginThrottleProperties(3, 10, Duration.ofMinutes(15))));
        caller = new AuthenticatedUser(userId, tenantId, "customer@example.com", "Sample Customer", null, true, true);
    }

    private UserAccountSnapshot account(boolean active, TenantStatus tenantStatus) {
        return new UserAccountSnapshot(userId, tenantId, "customer@example.com", "Sample Customer", currentHash,
                UserRole.CUSTOMER, active, tenantStatus, true);
    }

    private void givenEligibleAccount() {
        when(directory.findById(userId)).thenReturn(Optional.of(account(true, TenantStatus.ACTIVE)));
    }

    private static ChangePasswordRequest request(String current, String newPassword, String confirm) {
        return new ChangePasswordRequest(current, newPassword, confirm);
    }

    private ChangePasswordRequest valid() {
        return request(CURRENT, NEW, NEW);
    }

    private static void assertValidationFailure(Runnable action, String field, String message) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(RequestValidationException.class,
                ex -> assertThat(ex.getErrors()).contains(new ApiFieldError(field, message)));
    }

    @Test
    void storesOnlyAHashOfTheNewPasswordAndLiftsTheFirstLoginRestriction() {
        givenEligibleAccount();
        when(directory.changePassword(eq(userId), eq(currentHash), any(), any(Instant.class))).thenReturn(true);

        AuthenticatedUser result = service.changePassword(caller, valid(), CLIENT);

        ArgumentCaptor<String> newHash = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Instant> changedAt = ArgumentCaptor.forClass(Instant.class);
        verify(directory).changePassword(eq(userId), eq(currentHash), newHash.capture(), changedAt.capture());
        assertThat(newHash.getValue()).startsWith("{bcrypt}").isNotEqualTo(NEW).isNotEqualTo(currentHash);
        assertThat(newHash.getValue()).doesNotContain(NEW);
        assertThat(passwordEncoder.matches(NEW, newHash.getValue())).isTrue();
        assertThat(changedAt.getValue()).isNotNull();

        assertThat(result.isMustChangePassword()).isFalse();
        assertThat(result.getUserId()).isEqualTo(userId);
        assertThat(result.getTenantId()).isEqualTo(tenantId);
        assertThat(result.getPassword()).isNull();
        assertThat(result.getAuthorities()).extracting(Object::toString).containsExactly(AuthenticatedUser.ROLE_CUSTOMER);
    }

    @Test
    void rejectsAMismatchedConfirmationWithoutTouchingTheAccount() {
        assertValidationFailure(() -> service.changePassword(caller, request(CURRENT, NEW, NEW + "x"), CLIENT),
                "confirmPassword", "Password confirmation does not match the new password.");

        verifyNoInteractions(directory);
    }

    @Test
    void appliesThePasswordPolicyToTheNewPassword() {
        assertValidationFailure(() -> service.changePassword(caller, request(CURRENT, "Short-1", "Short-1"), CLIENT),
                "newPassword", "Password must be at least 12 characters long.");
        assertValidationFailure(() -> service.changePassword(caller, request(CURRENT, "a".repeat(129), "a".repeat(129)), CLIENT),
                "newPassword", "Password must be at most 128 characters long.");
        assertValidationFailure(() -> service.changePassword(caller, request(CURRENT, "   ", "   "), CLIENT),
                "newPassword", "Password must not be blank.");
        assertValidationFailure(() -> service.changePassword(caller, request(CURRENT, "password1234", "password1234"), CLIENT),
                "newPassword", "Password is too common. Choose a less predictable password.");

        verifyNoInteractions(directory);
    }

    @Test
    void rejectsAWrongCurrentPassword() {
        givenEligibleAccount();

        assertValidationFailure(() -> service.changePassword(caller, request("Wrong-Current-123", NEW, NEW), CLIENT),
                "currentPassword", "Current password is incorrect.");

        verify(directory, never()).changePassword(any(), any(), any(), any());
    }

    @Test
    void rejectsANewPasswordThatEqualsTheCurrentOne() {
        givenEligibleAccount();

        assertValidationFailure(() -> service.changePassword(caller, request(CURRENT, CURRENT, CURRENT), CLIENT),
                "newPassword", "New password must be different from the current password.");

        verify(directory, never()).changePassword(any(), any(), any(), any());
    }

    @Test
    void wrongCurrentPasswordsAreThrottledSoASessionCannotBeUsedToGuessIt() {
        givenEligibleAccount();
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.changePassword(caller, request("Wrong-Current-123", NEW, NEW), CLIENT))
                    .isInstanceOf(RequestValidationException.class);
        }

        assertThatThrownBy(() -> service.changePassword(caller, valid(), CLIENT))
                .isInstanceOf(TooManyRequestsException.class);
        verify(directory, never()).changePassword(any(), any(), any(), any());
    }

    @Test
    void reportsAConcurrentChangeAsAConflict() {
        givenEligibleAccount();
        when(directory.changePassword(any(), any(), any(), any())).thenReturn(false);

        assertThatThrownBy(() -> service.changePassword(caller, valid(), CLIENT)).isInstanceOf(ConflictException.class);
    }

    @Test
    void refusesWhenTheAccountNoLongerExistsOrIsNoLongerEligible() {
        when(directory.findById(userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.changePassword(caller, valid(), CLIENT)).isInstanceOf(UnauthorizedException.class);

        when(directory.findById(userId)).thenReturn(Optional.of(account(true, TenantStatus.SUSPENDED)));
        assertThatThrownBy(() -> service.changePassword(caller, valid(), CLIENT)).isInstanceOf(UnauthorizedException.class);

        when(directory.findById(userId)).thenReturn(Optional.of(account(false, TenantStatus.ACTIVE)));
        assertThatThrownBy(() -> service.changePassword(caller, valid(), CLIENT)).isInstanceOf(UnauthorizedException.class);

        verify(directory, never()).changePassword(any(), any(), any(), any());
    }

    @Test
    void neverLogsOrExposesPasswordsInExceptions() {
        givenEligibleAccount();
        when(directory.changePassword(any(), any(), any(), any())).thenReturn(true);
        Logger logger = (Logger) LoggerFactory.getLogger("com.wedora");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level previous = logger.getLevel();
        logger.setLevel(Level.TRACE);
        try {
            service.changePassword(caller, valid(), CLIENT);
            RequestValidationException failure = org.assertj.core.api.Assertions.catchThrowableOfType(
                    RequestValidationException.class,
                    () -> service.changePassword(caller, request("Wrong-Current-123", NEW, NEW), CLIENT));

            assertThat(appender.list).isNotEmpty();
            for (ILoggingEvent event : appender.list) {
                assertThat(event.getFormattedMessage()).doesNotContain(CURRENT).doesNotContain(NEW)
                        .doesNotContain("Wrong-Current-123").doesNotContain(currentHash);
            }
            assertThat(failure.getErrors().toString()).doesNotContain(CURRENT).doesNotContain(NEW).doesNotContain("Wrong-Current-123");
            assertThat(valid().toString()).doesNotContain(CURRENT).doesNotContain(NEW);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previous);
        }
    }
}
