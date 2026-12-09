package com.wedora.modules.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class PasswordPolicyTests {

    private final PasswordPolicy policy = new PasswordPolicy(new PasswordPolicyProperties(12, 128, 72, true));

    @Test
    void acceptsAnOrdinaryLongEnoughPassword() {
        assertThat(policy.validate("Correct-Horse-Battery-9")).isEmpty();
        assertThat(policy.validate("exactly12chr")).isEmpty();
        assertThat(policy.validate("a passphrase with spaces")).isEmpty();
    }

    @Test
    void rejectsBlankAndWhitespaceOnlyPasswords() {
        assertThat(policy.validate(null)).containsExactly("Password must not be blank.");
        assertThat(policy.validate("")).containsExactly("Password must not be blank.");
        assertThat(policy.validate("               ")).containsExactly("Password must not be blank.");
    }

    @Test
    void rejectsPasswordsShorterThanTheMinimum() {
        assertThat(policy.validate("Short-Pass1")).containsExactly("Password must be at least 12 characters long.");
    }

    @Test
    void rejectsPasswordsLongerThanTheMaximum() {
        List<String> violations = policy.validate("a".repeat(129));

        assertThat(violations).containsExactly("Password must be at most 128 characters long.");
    }

    @Test
    void rejectsPasswordsThatBcryptWouldSilentlyTruncate() {
        // 100 characters is within max-length but beyond the 72 bytes BCrypt uses.
        assertThat(policy.validate("x9".repeat(50)))
                .containsExactly("Password is too long to be stored securely (limit 72 bytes).");
        // Multi-byte characters count by their UTF-8 size: 30 characters of 3 bytes each = 90 bytes.
        assertThat(policy.validate("€".repeat(30)))
                .containsExactly("Password is too long to be stored securely (limit 72 bytes).");
    }

    @Test
    void theByteLimitIsConfigurable() {
        PasswordPolicy relaxed = new PasswordPolicy(new PasswordPolicyProperties(12, 128, 256, true));

        assertThat(relaxed.validate("x9".repeat(50))).isEmpty();
    }

    @Test
    void rejectsCommonPasswordsIgnoringCase() {
        assertThat(policy.validate("password1234")).containsExactly("Password is too common. Choose a less predictable password.");
        assertThat(policy.validate("PassWord1234")).containsExactly("Password is too common. Choose a less predictable password.");
        assertThat(policy.validate("  password1234  ")).isNotEmpty();
    }

    @Test
    void theBlocklistCanBeSwitchedOff() {
        PasswordPolicy permissive = new PasswordPolicy(new PasswordPolicyProperties(12, 128, 72, false));

        assertThat(permissive.validate("password1234")).isEmpty();
    }

    @Test
    void reportsEveryBrokenRuleWithoutRevealingThePassword() {
        String password = "tooShort";

        List<String> violations = policy.validate(password);

        assertThat(violations).isNotEmpty();
        assertThat(violations).noneMatch(message -> message.contains(password));
    }

    @Test
    void rejectsInconsistentConfiguration() {
        assertThatThrownBy(() -> new PasswordPolicyProperties(4, 128, 72, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PasswordPolicyProperties(12, 10, 72, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PasswordPolicyProperties(12, 128, 8, true)).isInstanceOf(IllegalArgumentException.class);
    }
}
