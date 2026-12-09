package com.wedora.modules.auth.security;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * The single place that decides whether a password is acceptable. Rules are deliberately simple (length, size limit
 * of the hashing algorithm, a short list of well-known passwords) instead of arbitrary composition rules.
 * Returned messages describe the rule that failed and never contain the password.
 */
@Component
public class PasswordPolicy {

    private static final String BLOCKLIST_RESOURCE = "/password-blocklist.txt";

    private final PasswordPolicyProperties properties;
    private final Set<String> commonPasswords;

    public PasswordPolicy(PasswordPolicyProperties properties) {
        this.properties = properties;
        this.commonPasswords = properties.rejectCommonPasswords() ? loadBlocklist() : Set.of();
    }

    /** @return human-readable violations; empty when the password is acceptable */
    public List<String> validate(String password) {
        if (password == null || password.isBlank()) {
            return List.of("Password must not be blank.");
        }
        List<String> violations = new ArrayList<>();
        if (password.length() < properties.minLength()) {
            violations.add("Password must be at least " + properties.minLength() + " characters long.");
        }
        if (password.length() > properties.maxLength()) {
            violations.add("Password must be at most " + properties.maxLength() + " characters long.");
        } else if (password.getBytes(StandardCharsets.UTF_8).length > properties.maxBytes()) {
            violations.add("Password is too long to be stored securely (limit " + properties.maxBytes() + " bytes).");
        }
        if (commonPasswords.contains(password.strip().toLowerCase(Locale.ROOT))) {
            violations.add("Password is too common. Choose a less predictable password.");
        }
        return violations;
    }

    private static Set<String> loadBlocklist() {
        try (InputStream in = PasswordPolicy.class.getResourceAsStream(BLOCKLIST_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(BLOCKLIST_RESOURCE + " is missing from the classpath");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            return reader.lines()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .map(line -> line.toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
