package com.wedora.modules.auth.service;

import com.wedora.common.exception.TooManyRequestsException;
import com.wedora.modules.auth.security.LoginThrottleProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Lightweight in-memory brute-force protection for the login endpoint, with no external infrastructure.
 *
 * <p>Failures are counted in a sliding window per (e-mail, client address) and per e-mail. Counting by pair means an
 * attacker cannot lock a customer out from his own address; the per-e-mail ceiling still bounds distributed guessing.
 * Unknown e-mails are counted exactly like known ones, so throttling reveals nothing about accounts.
 *
 * <p>Limitations: state is per application instance and lost on restart (acceptable for a single-instance MVP), and
 * the client address is {@code getRemoteAddr()}, which is only the real client when the server is configured to
 * honour the reverse proxy's forwarded headers.
 */
@Component
public class LoginThrottle {

    private static final int PURGE_THRESHOLD = 10_000;
    private static final Logger log = LoggerFactory.getLogger(LoginThrottle.class);

    private final LoginThrottleProperties properties;
    private final Clock clock;
    private final ConcurrentMap<String, Deque<Instant>> failuresPerAccountAndClient = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Deque<Instant>> failuresPerAccount = new ConcurrentHashMap<>();

    @Autowired
    public LoginThrottle(LoginThrottleProperties properties) {
        this(properties, Clock.systemUTC());
    }

    LoginThrottle(LoginThrottleProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** @throws TooManyRequestsException when a limit is reached; the password must not be checked in that case */
    public void checkAllowed(String email, String clientAddress) {
        Instant now = clock.instant();
        Duration wait = max(
                waitTime(failuresPerAccountAndClient, pairKey(email, clientAddress), properties.maxFailuresPerAccountAndClient(), now),
                waitTime(failuresPerAccount, email, properties.maxFailuresPerAccount(), now));
        if (!wait.isZero()) {
            log.warn("Login throttled [retryAfterSeconds={}]", wait.toSeconds());
            throw new TooManyRequestsException("Too many failed login attempts. Please try again later.", wait);
        }
    }

    public void recordFailure(String email, String clientAddress) {
        Instant now = clock.instant();
        add(failuresPerAccountAndClient, pairKey(email, clientAddress), now);
        add(failuresPerAccount, email, now);
        purgeIfLarge(failuresPerAccountAndClient, now);
        purgeIfLarge(failuresPerAccount, now);
    }

    /** A successful login clears the (e-mail, client) counter. */
    public void recordSuccess(String email, String clientAddress) {
        failuresPerAccountAndClient.remove(pairKey(email, clientAddress));
    }

    private static String pairKey(String email, String clientAddress) {
        return email + '|' + clientAddress;
    }

    private Duration waitTime(ConcurrentMap<String, Deque<Instant>> failures, String key, int limit, Instant now) {
        Deque<Instant> window = failures.get(key);
        if (window == null) {
            return Duration.ZERO;
        }
        synchronized (window) {
            prune(window, now);
            if (window.size() < limit) {
                return Duration.ZERO;
            }
            return Duration.between(now, window.peekFirst().plus(properties.window()));
        }
    }

    private void add(ConcurrentMap<String, Deque<Instant>> failures, String key, Instant now) {
        Deque<Instant> window = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (window) {
            prune(window, now);
            window.addLast(now);
        }
    }

    private void prune(Deque<Instant> window, Instant now) {
        while (!window.isEmpty() && !window.peekFirst().plus(properties.window()).isAfter(now)) {
            window.pollFirst();
        }
    }

    private void purgeIfLarge(ConcurrentMap<String, Deque<Instant>> failures, Instant now) {
        if (failures.size() > PURGE_THRESHOLD) {
            failures.entrySet().removeIf(entry -> {
                synchronized (entry.getValue()) {
                    prune(entry.getValue(), now);
                    return entry.getValue().isEmpty();
                }
            });
        }
    }

    private static Duration max(Duration first, Duration second) {
        return first.compareTo(second) >= 0 ? first : second;
    }
}
