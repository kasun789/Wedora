package com.wedora.modules.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wedora.common.exception.TooManyRequestsException;
import com.wedora.modules.auth.security.LoginThrottleProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LoginThrottleTests {

    private static final String EMAIL = "customer@example.com";
    private static final String CLIENT = "10.0.0.1";

    private MutableClock clock;
    private LoginThrottle throttle;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-07T10:00:00Z"));
        throttle = new LoginThrottle(new LoginThrottleProperties(3, 5, Duration.ofMinutes(15)), clock);
    }

    private void fail(String email, String client, int times) {
        for (int i = 0; i < times; i++) {
            throttle.recordFailure(email, client);
        }
    }

    @Test
    void allowsAttemptsBelowTheLimit() {
        fail(EMAIL, CLIENT, 2);

        assertThatCode(() -> throttle.checkAllowed(EMAIL, CLIENT)).doesNotThrowAnyException();
    }

    @Test
    void blocksAClientAfterTooManyFailuresAndReportsTheWait() {
        fail(EMAIL, CLIENT, 3);

        assertThatThrownBy(() -> throttle.checkAllowed(EMAIL, CLIENT))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        ex -> assertThat(ex.getRetryAfter()).isEqualTo(Duration.ofMinutes(15)));
    }

    @Test
    void doesNotBlockOtherClientsOrOtherAccountsForTheSamePair() {
        fail(EMAIL, CLIENT, 3);

        assertThatCode(() -> throttle.checkAllowed(EMAIL, "10.0.0.2")).doesNotThrowAnyException();
        assertThatCode(() -> throttle.checkAllowed("other@example.com", CLIENT)).doesNotThrowAnyException();
    }

    @Test
    void limitsDistributedGuessingAgainstOneAccount() {
        fail(EMAIL, "10.0.0.1", 2);
        fail(EMAIL, "10.0.0.2", 2);
        fail(EMAIL, "10.0.0.3", 1);

        assertThatThrownBy(() -> throttle.checkAllowed(EMAIL, "10.0.0.9")).isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void failuresExpireAfterTheWindow() {
        fail(EMAIL, CLIENT, 3);
        clock.advance(Duration.ofMinutes(15));

        assertThatCode(() -> throttle.checkAllowed(EMAIL, CLIENT)).doesNotThrowAnyException();
    }

    @Test
    void retryAfterShrinksAsTimePasses() {
        fail(EMAIL, CLIENT, 3);
        clock.advance(Duration.ofMinutes(10));

        assertThatThrownBy(() -> throttle.checkAllowed(EMAIL, CLIENT))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        ex -> assertThat(ex.getRetryAfter()).isEqualTo(Duration.ofMinutes(5)));
    }

    @Test
    void successClearsTheCounterOfThatClient() {
        fail(EMAIL, CLIENT, 2);
        throttle.recordSuccess(EMAIL, CLIENT);
        fail(EMAIL, CLIENT, 2);

        assertThatCode(() -> throttle.checkAllowed(EMAIL, CLIENT)).doesNotThrowAnyException();
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThatThrownBy(() -> new LoginThrottleProperties(0, 5, Duration.ofMinutes(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginThrottleProperties(3, 5, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }

    private static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
