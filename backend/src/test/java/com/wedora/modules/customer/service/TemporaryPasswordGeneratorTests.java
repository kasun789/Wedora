package com.wedora.modules.customer.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TemporaryPasswordGeneratorTests {

    private final TemporaryPasswordGenerator generator = new TemporaryPasswordGenerator();

    @Test
    void generatesPasswordsOfTheDocumentedLengthContainingEveryCharacterClass() {
        for (int i = 0; i < 500; i++) {
            String password = generator.generate();

            assertThat(password).hasSize(TemporaryPasswordGenerator.LENGTH);
            assertThat(password).matches(".*[" + TemporaryPasswordGenerator.UPPER + "].*");
            assertThat(password).matches(".*[" + TemporaryPasswordGenerator.LOWER + "].*");
            assertThat(password).matches(".*[" + TemporaryPasswordGenerator.DIGITS + "].*");
            assertThat(password).matches(".*[" + java.util.regex.Pattern.quote(TemporaryPasswordGenerator.SYMBOLS) + "].*");
        }
    }

    @Test
    void neverUsesLookAlikeCharacters() {
        for (int i = 0; i < 500; i++) {
            assertThat(generator.generate()).doesNotContain("0", "O", "1", "l", "I");
        }
    }

    @Test
    void generatedPasswordsAreNotRepeated() {
        Set<String> passwords = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            passwords.add(generator.generate());
        }

        assertThat(passwords).hasSize(2000);
    }
}
