package com.wedora.modules.auth.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Password policy for customer-chosen passwords ({@code wedora.security.password.*}).
 *
 * @param minLength             minimum number of characters
 * @param maxLength             maximum number of characters
 * @param maxBytes              maximum size in UTF-8 bytes. BCrypt only uses the first 72 bytes of a password, so longer
 *                              input would be silently truncated; it is rejected instead
 * @param rejectCommonPasswords reject passwords found in the built-in blocklist
 */
@ConfigurationProperties(prefix = "wedora.security.password")
public record PasswordPolicyProperties(
        @DefaultValue("12") int minLength,
        @DefaultValue("128") int maxLength,
        @DefaultValue("72") int maxBytes,
        @DefaultValue("true") boolean rejectCommonPasswords) {

    public PasswordPolicyProperties {
        if (minLength < 8) {
            throw new IllegalArgumentException("wedora.security.password.min-length must be at least 8");
        }
        if (maxLength < minLength || maxBytes < minLength) {
            throw new IllegalArgumentException(
                    "wedora.security.password.max-length and max-bytes must not be smaller than min-length");
        }
    }
}
