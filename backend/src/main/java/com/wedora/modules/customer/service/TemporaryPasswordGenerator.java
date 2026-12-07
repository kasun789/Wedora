package com.wedora.modules.customer.service;

import java.security.SecureRandom;
import org.springframework.stereotype.Component;

/**
 * Generates temporary passwords with a cryptographically secure random source.
 *
 * <p>Initial policy: 16 characters containing at least one upper-case letter, one lower-case letter, one digit and
 * one symbol, drawn from an alphabet without look-alike characters (no 0/O, 1/l/I) because administrators relay the
 * password to customers by hand. That is roughly 90 bits of entropy. The final policy for customer-chosen passwords
 * belongs to the password-change ticket (WED-006).
 */
@Component
public class TemporaryPasswordGenerator {

    static final int LENGTH = 16;
    static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    static final String LOWER = "abcdefghijkmnopqrstuvwxyz";
    static final String DIGITS = "23456789";
    static final String SYMBOLS = "@#$%&*!?";
    private static final String ALL = UPPER + LOWER + DIGITS + SYMBOLS;

    private final SecureRandom random;

    public TemporaryPasswordGenerator() {
        this(new SecureRandom());
    }

    TemporaryPasswordGenerator(SecureRandom random) {
        this.random = random;
    }

    public String generate() {
        char[] password = new char[LENGTH];
        password[0] = pick(UPPER);
        password[1] = pick(LOWER);
        password[2] = pick(DIGITS);
        password[3] = pick(SYMBOLS);
        for (int i = 4; i < LENGTH; i++) {
            password[i] = pick(ALL);
        }
        // Fisher-Yates shuffle so the guaranteed characters are not always in the first positions.
        for (int i = LENGTH - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            char swap = password[i];
            password[i] = password[j];
            password[j] = swap;
        }
        return new String(password);
    }

    private char pick(String alphabet) {
        return alphabet.charAt(random.nextInt(alphabet.length()));
    }
}
