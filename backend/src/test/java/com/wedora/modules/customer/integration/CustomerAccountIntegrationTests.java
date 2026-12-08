package com.wedora.modules.customer.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wedora.common.api.ApiPaths;
import com.wedora.common.exception.ConflictException;
import com.wedora.modules.customer.dto.CreateCustomerRequest;
import com.wedora.modules.customer.dto.CustomerCreationResponse;
import com.wedora.modules.customer.service.CustomerAccountService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Customer provisioning against a real PostgreSQL 16 (Testcontainers; requires Docker, skipped without it).
 * Starting the context also proves that Flyway's V1 migration applies and that Hibernate's schema validation
 * (ddl-auto: validate) accepts the entity mappings.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class CustomerAccountIntegrationTests {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private CustomerAccountService service;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void emptyTables() {
        jdbc.update("DELETE FROM users");
        jdbc.update("DELETE FROM tenants");
    }

    private static CreateCustomerRequest request(String email) {
        return new CreateCustomerRequest("Sample Customer", email, "0771234567");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    // ---- persistence and relationships ----

    @Test
    void createsOneTenantAndOneLinkedCustomerUser() {
        CustomerCreationResponse response = service.createCustomerAccount(request("Customer@Example.com"), null);

        assertThat(count("tenants")).isEqualTo(1);
        assertThat(count("users")).isEqualTo(1);

        Map<String, Object> user = jdbc.queryForMap(
                "SELECT role, email, phone_number, must_change_password, is_active, tenant_id, created_by, "
                        + "temporary_password_issued_at, created_at FROM users");
        assertThat(user.get("role")).isEqualTo("CUSTOMER");
        assertThat(user.get("email")).isEqualTo("customer@example.com");
        assertThat(user.get("phone_number")).isEqualTo("+94771234567");
        assertThat(user.get("must_change_password")).isEqualTo(true);
        assertThat(user.get("is_active")).isEqualTo(true);
        assertThat(user.get("tenant_id")).isEqualTo(response.customerId());
        assertThat(user.get("temporary_password_issued_at")).isNotNull();
        assertThat(user.get("created_at")).isNotNull();

        assertThat(jdbc.queryForObject("SELECT status FROM tenants WHERE id = ?", String.class, response.customerId()))
                .isEqualTo("ACTIVE");
    }

    @Test
    void storesOnlyAHashAndNeverThePlaintextPassword() {
        CustomerCreationResponse response = service.createCustomerAccount(request("hash@example.com"), null);
        String plaintext = response.temporaryPassword();

        String storedHash = jdbc.queryForObject("SELECT password_hash FROM users", String.class);
        assertThat(storedHash).isNotEqualTo(plaintext).startsWith("{bcrypt}");
        assertThat(passwordEncoder.matches(plaintext, storedHash)).isTrue();

        List<String> allRows = new ArrayList<>(jdbc.queryForList("SELECT u::text FROM users u", String.class));
        allRows.addAll(jdbc.queryForList("SELECT t::text FROM tenants t", String.class));
        assertThat(allRows).isNotEmpty().noneMatch(row -> row.contains(plaintext));
    }

    // ---- duplicates ----

    @Test
    void rejectsDuplicateEmailsRegardlessOfCase() {
        service.createCustomerAccount(request("dup@example.com"), null);

        assertThatThrownBy(() -> service.createCustomerAccount(request("DUP@Example.COM"), null))
                .isInstanceOf(ConflictException.class);

        assertThat(count("users")).isEqualTo(1);
        assertThat(count("tenants")).isEqualTo(1);
    }

    @Test
    void concurrentRequestsWithTheSameEmailCreateExactlyOneAccountAndNoOrphanTenant() throws Exception {
        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CyclicBarrier startTogether = new CyclicBarrier(threads);
        List<Future<Boolean>> outcomes = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            outcomes.add(pool.submit(() -> {
                startTogether.await();
                try {
                    service.createCustomerAccount(request("race@example.com"), null);
                    return true;
                } catch (ConflictException duplicate) {
                    return false;
                }
            }));
        }
        int created = 0;
        for (Future<Boolean> outcome : outcomes) {
            if (outcome.get(60, TimeUnit.SECONDS)) {
                created++;
            }
        }
        pool.shutdown();

        assertThat(created).isEqualTo(1);
        assertThat(count("users")).isEqualTo(1);
        assertThat(count("tenants")).isEqualTo(1);
    }

    // ---- database constraints ----

    private UUID insertTenant() {
        return jdbc.queryForObject("INSERT INTO tenants DEFAULT VALUES RETURNING id", UUID.class);
    }

    private void insertCustomer(UUID tenantId, String email, String phone) {
        jdbc.update("INSERT INTO users (role, tenant_id, full_name, email, phone_number, password_hash) "
                + "VALUES ('CUSTOMER', ?, 'Name', ?, ?, 'hash')", tenantId, email, phone);
    }

    @Test
    void databaseEnforcesUniqueEmail() {
        UUID tenantId = insertTenant();
        insertCustomer(tenantId, "same@example.com", "+94771234567");

        assertThatThrownBy(() -> insertCustomer(tenantId, "same@example.com", "+94771234567"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_users__email");
    }

    @Test
    void databaseRejectsNonNormalisedEmail() {
        UUID tenantId = insertTenant();

        assertThatThrownBy(() -> insertCustomer(tenantId, "Upper@Example.com", "+94771234567"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_users__email_normalized");
    }

    @Test
    void databaseRejectsInvalidPhoneNumber() {
        UUID tenantId = insertTenant();

        assertThatThrownBy(() -> insertCustomer(tenantId, "phone@example.com", "0771234567"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_users__phone_e164");
    }

    @Test
    void databaseRequiresATenantForCustomersAndForbidsOneForAdministrators() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO users (role, full_name, email, password_hash) "
                + "VALUES ('CUSTOMER', 'Name', 'notenant@example.com', 'hash')"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_users__role_tenant");

        UUID tenantId = insertTenant();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO users (role, tenant_id, full_name, email, password_hash) "
                + "VALUES ('ADMIN', ?, 'Name', 'admin@example.com', 'hash')", tenantId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsUnknownRole() {
        UUID tenantId = insertTenant();

        assertThatThrownBy(() -> jdbc.update("INSERT INTO users (role, tenant_id, full_name, email, password_hash) "
                + "VALUES ('OWNER', ?, 'Name', 'role@example.com', 'hash')", tenantId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_users__role");
    }

    @Test
    void databaseEnforcesForeignKeyToTenants() {
        assertThatThrownBy(() -> insertCustomer(UUID.randomUUID(), "fk@example.com", "+94771234567"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_users__tenants");
    }

    @Test
    void databaseRejectsUnknownTenantStatus() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO tenants (status) VALUES ('DELETED')"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_tenants__status");
    }

    // ---- authorization boundary with the real production wiring ----

    @Test
    void unauthenticatedRequestIsDeniedAndCreatesNothing() throws Exception {
        mockMvc.perform(post(ApiPaths.ADMIN + "/customers").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Sample\",\"email\":\"anon@example.com\",\"phoneNumber\":\"+94771234567\"}"))
                .andExpect(status().isUnauthorized());

        assertThat(count("users")).isZero();
        assertThat(count("tenants")).isZero();
    }
}
