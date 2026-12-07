package com.wedora.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * With no active profile the application must fall back to dev (never prod).
 * Loads configuration files only, so it needs no database. Fails if SPRING_PROFILES_ACTIVE is set in the environment.
 */
@SpringBootTest(classes = ProfileDefaultsTests.EmptyConfig.class)
class ProfileDefaultsTests {

    @Configuration
    static class EmptyConfig {
    }

    @Autowired
    private Environment env;

    @Test
    void devIsTheDefaultProfile() {
        assertThat(env.getActiveProfiles()).isEmpty();
        assertThat(env.getDefaultProfiles()).containsExactly("dev");
    }

    @Test
    void devProfileSettingsApplyByDefault() {
        assertThat(env.getProperty("wedora.cors.allowed-origins"))
                .isEqualTo("http://localhost:5173,http://localhost:5174");
        assertThat(env.getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("logging.level.com.wedora")).isEqualTo("DEBUG");
    }
}
