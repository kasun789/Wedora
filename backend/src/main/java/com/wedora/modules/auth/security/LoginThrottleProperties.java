package com.wedora.modules.auth.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limits for failed logins within a sliding window ({@code wedora.security.login.*}).
 *
 * @param maxFailuresPerAccountAndClient failures allowed for one e-mail from one client address
 * @param maxFailuresPerAccount          failures allowed for one e-mail from all clients together
 */
@ConfigurationProperties(prefix = "wedora.security.login")
public record LoginThrottleProperties(
        @DefaultValue("5") int maxFailuresPerAccountAndClient,
        @DefaultValue("20") int maxFailuresPerAccount,
        @DefaultValue("15m") Duration window) {

    public LoginThrottleProperties {
        if (maxFailuresPerAccountAndClient < 1 || maxFailuresPerAccount < 1) {
            throw new IllegalArgumentException("wedora.security.login failure limits must be at least 1");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("wedora.security.login.window must be a positive duration");
        }
    }
}
