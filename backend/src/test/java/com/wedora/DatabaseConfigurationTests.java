package com.wedora;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

/**
 * Verifies the safety-relevant database settings as loaded from application.yml.
 * Needs no database or Docker. Real database behaviour is covered by {@link DatabaseMigrationTests}.
 */
@SpringBootTest
@ActiveProfiles("test")
class DatabaseConfigurationTests {

    @Autowired
    private Environment env;

    @Test
    void hibernateNeverMutatesTheSchema() {
        assertThat(env.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
    }

    @Test
    void flywayIsEnabledWithStrictValidation() {
        assertThat(env.getProperty("spring.flyway.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("spring.flyway.locations")).isEqualTo("classpath:db/migration");
        assertThat(env.getProperty("spring.flyway.validate-on-migrate", Boolean.class)).isTrue();
        assertThat(env.getProperty("spring.flyway.out-of-order", Boolean.class)).isFalse();
        assertThat(env.getProperty("spring.flyway.baseline-on-migrate", Boolean.class)).isFalse();
        assertThat(env.getProperty("spring.flyway.clean-disabled", Boolean.class)).isTrue();
    }

    @Test
    void databaseFreeTestProfileReadinessDoesNotRequireDatabaseContributor() {
        assertThat(env.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState");
        assertThat(env.getProperty("management.endpoint.health.group.liveness.include"))
                .isEqualTo("livenessState");
    }
}
