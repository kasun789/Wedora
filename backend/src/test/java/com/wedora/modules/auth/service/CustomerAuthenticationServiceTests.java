package com.wedora.modules.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wedora.common.exception.TooManyRequestsException;
import com.wedora.common.exception.UnauthorizedException;
import com.wedora.modules.auth.security.AuthenticatedUser;
import com.wedora.modules.auth.security.CustomerAuthenticationProvider;
import com.wedora.modules.auth.security.CustomerUserDetailsService;
import com.wedora.modules.auth.security.LoginThrottleProperties;
import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.entity.TenantStatus;
import com.wedora.modules.customer.entity.UserRole;
import com.wedora.modules.customer.service.UserAccountDirectory;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Uses the real authentication provider and password encoder; only the account lookup is mocked.
 */
@ExtendWith(MockitoExtension.class)
class CustomerAuthenticationServiceTests {

    private static final String EMAIL = "customer@example.com";
    private static final String PASSWORD = "Correct-Horse-9!";
    private static final String CLIENT = "10.0.0.1";

    @Mock
    private UserAccountDirectory directory;

    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private CustomerAuthenticationService service;

    @BeforeEach
    void setUp() {
        CustomerAuthenticationProvider provider =
                new CustomerAuthenticationProvider(new CustomerUserDetailsService(directory), passwordEncoder);
        LoginThrottle throttle = new LoginThrottle(new LoginThrottleProperties(3, 10, Duration.ofMinutes(15)));
        service = new CustomerAuthenticationService(new ProviderManager(provider), directory, throttle);
    }

    private UserAccountSnapshot account(UserRole role, boolean active, TenantStatus tenantStatus, UUID tenantId,
                                        boolean mustChangePassword) {
        return new UserAccountSnapshot(UUID.randomUUID(), tenantId, EMAIL, "Sample Customer",
                passwordEncoder.encode(PASSWORD), role, active, tenantStatus, mustChangePassword);
    }

    private UserAccountSnapshot eligibleAccount(boolean mustChangePassword) {
        return account(UserRole.CUSTOMER, true, TenantStatus.ACTIVE, UUID.randomUUID(), mustChangePassword);
    }

    private void givenAccount(UserAccountSnapshot account) {
        when(directory.findByEmail(EMAIL)).thenReturn(Optional.of(account));
    }

    private String failureMessage(String password) {
        return catchUnauthorized(password).getMessage();
    }

    private UnauthorizedException catchUnauthorized(String password) {
        return catchUnauthorized(password, CLIENT);
    }

    private UnauthorizedException catchUnauthorized(String password, String clientAddress) {
        try {
            service.authenticate(EMAIL, password, clientAddress);
        } catch (UnauthorizedException ex) {
            return ex;
        }
        throw new AssertionError("expected UnauthorizedException");
    }

    @Test
    void authenticatesWithTheCorrectPasswordAndNormalisesTheEmail() {
        UserAccountSnapshot account = eligibleAccount(false);
        givenAccount(account);

        Authentication authentication = service.authenticate("  Customer@Example.COM ", PASSWORD, CLIENT);

        assertThat(authentication.isAuthenticated()).isTrue();
        AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
        assertThat(user.getUserId()).isEqualTo(account.userId());
        assertThat(user.getTenantId()).isEqualTo(account.tenantId());
        assertThat(user.getEmail()).isEqualTo(EMAIL);
        assertThat(user.isMustChangePassword()).isFalse();
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly(AuthenticatedUser.ROLE_CUSTOMER);
    }

    @Test
    void erasesThePasswordHashFromTheAuthenticatedPrincipal() {
        givenAccount(eligibleAccount(false));

        Authentication authentication = service.authenticate(EMAIL, PASSWORD, CLIENT);

        assertThat(((AuthenticatedUser) authentication.getPrincipal()).getPassword()).isNull();
        assertThat(authentication.getCredentials()).isNull();
    }

    @Test
    void recordsTheLastLoginOnlyOnSuccess() {
        UserAccountSnapshot account = eligibleAccount(false);
        givenAccount(account);

        service.authenticate(EMAIL, PASSWORD, CLIENT);

        verify(directory).recordSuccessfulLogin(eq(account.userId()), any(Instant.class));
    }

    @Test
    void temporaryPasswordAccountsGetOnlyThePasswordChangeAuthority() {
        givenAccount(eligibleAccount(true));

        Authentication authentication = service.authenticate(EMAIL, PASSWORD, CLIENT);

        assertThat(((AuthenticatedUser) authentication.getPrincipal()).isMustChangePassword()).isTrue();
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly(AuthenticatedUser.PASSWORD_CHANGE_REQUIRED);
    }

    @Test
    void rejectsAnIncorrectPassword() {
        givenAccount(eligibleAccount(false));

        assertThat(failureMessage("wrong-password")).isEqualTo("Invalid email or password.");

        verify(directory, never()).recordSuccessfulLogin(any(), any());
    }

    @Test
    void rejectsAnUnknownAccountWithTheSameMessage() {
        when(directory.findByEmail(EMAIL)).thenReturn(Optional.empty());

        assertThat(failureMessage(PASSWORD)).isEqualTo("Invalid email or password.");

        verify(directory, never()).recordSuccessfulLogin(any(), any());
    }

    @Test
    void rejectsIneligibleAccountsEvenWithTheCorrectPasswordAndWithTheSameMessage() {
        UUID tenantId = UUID.randomUUID();
        UserAccountSnapshot[] ineligible = {
                account(UserRole.CUSTOMER, false, TenantStatus.ACTIVE, tenantId, false),
                account(UserRole.CUSTOMER, true, TenantStatus.SUSPENDED, tenantId, false),
                account(UserRole.ADMIN, true, null, null, false),
                account(UserRole.CUSTOMER, true, null, null, false)
        };

        Set<String> messages = new HashSet<>();
        for (int i = 0; i < ineligible.length; i++) {
            UserAccountSnapshot account = ineligible[i];
            givenAccount(account);
            messages.add(catchUnauthorized(PASSWORD, CLIENT + i).getMessage());
        }

        assertThat(messages).containsExactly("Invalid email or password.");
        verify(directory, never()).recordSuccessfulLogin(any(), any());
    }

    @Test
    void blocksFurtherAttemptsAfterRepeatedFailuresEvenWithTheCorrectPassword() {
        givenAccount(eligibleAccount(false));
        for (int i = 0; i < 3; i++) {
            catchUnauthorized("wrong-password");
        }

        assertThatThrownBy(() -> service.authenticate(EMAIL, PASSWORD, CLIENT))
                .isInstanceOf(TooManyRequestsException.class);
        verify(directory, never()).recordSuccessfulLogin(any(), any());
    }

    @Test
    void aSuccessfulLoginResetsTheClientCounter() {
        givenAccount(eligibleAccount(false));
        catchUnauthorized("wrong-password");
        catchUnauthorized("wrong-password");
        service.authenticate(EMAIL, PASSWORD, CLIENT);
        catchUnauthorized("wrong-password");
        catchUnauthorized("wrong-password");

        assertThatCode(() -> service.authenticate(EMAIL, PASSWORD, CLIENT)).doesNotThrowAnyException();
    }

    @Test
    void databaseFailuresAreNotReportedAsBadCredentials() {
        when(directory.findByEmail(EMAIL)).thenThrow(new DataAccessResourceFailureException("database unavailable"));

        assertThatThrownBy(() -> service.authenticate(EMAIL, PASSWORD, CLIENT))
                .isInstanceOf(AuthenticationServiceException.class)
                .isNotInstanceOf(UnauthorizedException.class);
    }

    @Test
    void neverLogsPasswordsOrHashes() {
        UserAccountSnapshot account = eligibleAccount(false);
        givenAccount(account);
        Logger logger = (Logger) LoggerFactory.getLogger("com.wedora");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level previousLevel = logger.getLevel();
        logger.setLevel(Level.TRACE);
        try {
            service.authenticate(EMAIL, PASSWORD, CLIENT);
            catchUnauthorized("another-wrong-password");

            assertThat(appender.list).isNotEmpty();
            for (ILoggingEvent event : appender.list) {
                assertThat(event.getFormattedMessage())
                        .doesNotContain(PASSWORD)
                        .doesNotContain("another-wrong-password")
                        .doesNotContain(account.passwordHash())
                        .doesNotContain(EMAIL);
            }
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }
    }
}
