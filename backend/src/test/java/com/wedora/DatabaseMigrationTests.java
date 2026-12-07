package com.wedora;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration tests against a real PostgreSQL 16 started by Testcontainers.
 * REQUIRES a running Docker daemon; the class is skipped (and reported as skipped) when Docker is unavailable.
 * Deliberately does not use the "test" profile, so the real datasource, Flyway and JPA auto-configuration run.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class DatabaseMigrationTests {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void connectsToPostgreSql16() {
        Integer one = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
        Integer versionNum = jdbcTemplate.queryForObject("SELECT current_setting('server_version_num')::int", Integer.class);

        assertThat(one).isEqualTo(1);
        assertThat(versionNum).isGreaterThanOrEqualTo(160000);
    }

    @Test
    void flywayUsesTheApplicationDataSourceAndValidates() {
        assertThat(flyway.getConfiguration().getDataSource()).isSameAs(dataSource);
        assertThat(flyway.getConfiguration().isValidateOnMigrate()).isTrue();
        assertThat(flyway.getConfiguration().isCleanDisabled()).isTrue();

        // No migrations exist yet (WED-002 adds infrastructure only); validation must still succeed.
        flyway.validate();
        assertThat(flyway.info().all()).isEmpty();
    }

    @Test
    void hibernateCreatedNoTables() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);

        // Only Flyway's own bookkeeping table may exist; anything else would mean schema generation or an unexpected migration.
        assertThat(tables).isSubsetOf("flyway_schema_history");
    }
}
