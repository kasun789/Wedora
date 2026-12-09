package com.wedora.modules.auth.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wedora.common.api.ApiPaths;
import com.wedora.common.exception.ConflictException;
import com.wedora.common.exception.RequestValidationException;
import com.wedora.modules.auth.dto.ChangePasswordRequest;
import com.wedora.modules.auth.security.AuthenticatedUser;
import com.wedora.modules.auth.service.PasswordChangeService;
import com.wedora.modules.customer.dto.CreateCustomerRequest;
import com.wedora.modules.customer.dto.CustomerCreationResponse;
import com.wedora.modules.customer.service.CustomerAccountService;
import java.sql.Timestamp;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * First-login password change against a real PostgreSQL 16 (Testcontainers; requires Docker, skipped without it).
 * Accounts come from the real WED-004 provisioning service, so the generated temporary password is the one used.
 * Starting the context also proves that migration V3 applies and that Hibernate's schema validation still passes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class PasswordChangeIntegrationTests {

    private static final String NEW = "Brand-New-Passw0rd-456";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private CustomerAccountService accounts;

    @Autowired
    private PasswordChangeService passwordChangeService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void emptyTables() {
        jdbc.update("DELETE FROM users");
        jdbc.update("DELETE FROM tenants");
    }

    private static String uniqueEmail() {
        return "customer-" + UUID.randomUUID() + "@example.com";
    }

    private CustomerCreationResponse createCustomer(String email) {
        return accounts.createCustomerAccount(new CreateCustomerRequest("Sample Customer", email, "0771234567"), null);
    }

    private MvcResult login(String email, String password) throws Exception {
        return mockMvc.perform(post(ApiPaths.V1 + "/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")).andReturn();
    }

    private MvcResult change(MockHttpSession session, String current, String newPassword) throws Exception {
        return mockMvc.perform(post(ApiPaths.V1 + "/auth/change-password").with(csrf()).session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + newPassword
                        + "\",\"confirmPassword\":\"" + newPassword + "\"}")).andReturn();
    }

    private Map<String, Object> row(String email) {
        return jdbc.queryForMap("SELECT password_hash, must_change_password, password_changed_at, "
                + "temporary_password_issued_at FROM users WHERE email = ?", email);
    }

    @Test
    void migrationV3AddsThePasswordChangedColumn() {
        Integer column = jdbc.queryForObject("SELECT count(*) FROM information_schema.columns "
                + "WHERE table_name = 'users' AND column_name = 'password_changed_at'", Integer.class);
        List<String> versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class);

        assertThat(column).isEqualTo(1);
        assertThat(versions).contains("1", "2", "3");
    }

    @Test
    void theFirstLoginChangeIsPersistedAsAHashAndLiftsTheRestriction() throws Exception {
        String email = uniqueEmail();
        CustomerCreationResponse created = createCustomer(email);
        String temporary = created.temporaryPassword();
        Map<String, Object> before = row(email);
        assertThat(before.get("must_change_password")).isEqualTo(true);
        assertThat(before.get("password_changed_at")).isNull();
        assertThat(before.get("temporary_password_issued_at")).isNotNull();

        MockHttpSession session = (MockHttpSession) login(email, temporary).getRequest().getSession(false);
        mockMvc.perform(post(ApiPaths.V1 + "/customer-test").with(csrf()).session(session)).andExpect(status().isForbidden());
        MvcResult result = change(session, temporary, NEW);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        Map<String, Object> after = row(email);
        String hash = (String) after.get("password_hash");
        assertThat(hash).startsWith("{bcrypt}").isNotEqualTo(before.get("password_hash")).doesNotContain(NEW);
        assertThat(passwordEncoder.matches(NEW, hash)).isTrue();
        assertThat(after.get("must_change_password")).isEqualTo(false);
        assertThat(after.get("password_changed_at")).isNotNull();
        assertThat(after.get("temporary_password_issued_at")).isNull();
        assertThat(jdbc.queryForList("SELECT u::text FROM users u", String.class)).noneMatch(r -> r.contains(NEW) || r.contains(temporary));
        mockMvc.perform(get(ApiPaths.V1 + "/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mustChangePassword").value(false));
    }

    @Test
    void afterTheChangeOnlyTheNewPasswordLogsIn() throws Exception {
        String email = uniqueEmail();
        String temporary = createCustomer(email).temporaryPassword();
        MockHttpSession session = (MockHttpSession) login(email, temporary).getRequest().getSession(false);
        assertThat(change(session, temporary, NEW).getResponse().getStatus()).isEqualTo(200);

        assertThat(login(email, temporary).getResponse().getStatus()).isEqualTo(401);
        MvcResult fresh = login(email, NEW);
        assertThat(fresh.getResponse().getStatus()).isEqualTo(200);
        assertThat(fresh.getResponse().getContentAsString()).contains("\"mustChangePassword\":false");
    }

    @Test
    void aRejectedChangeLeavesTheStoredPasswordUntouched() throws Exception {
        String email = uniqueEmail();
        String temporary = createCustomer(email).temporaryPassword();
        String hashBefore = (String) row(email).get("password_hash");
        MockHttpSession session = (MockHttpSession) login(email, temporary).getRequest().getSession(false);

        assertThat(change(session, "Wrong-Current-123", NEW).getResponse().getStatus()).isEqualTo(400);
        assertThat(change(session, temporary, "short").getResponse().getStatus()).isEqualTo(400);
        assertThat(change(session, temporary, temporary).getResponse().getStatus()).isEqualTo(400);

        assertThat(row(email).get("password_hash")).isEqualTo(hashBefore);
        assertThat(row(email).get("must_change_password")).isEqualTo(true);
    }

    @Test
    void changingOneCustomersPasswordNeverTouchesAnother() throws Exception {
        String emailA = uniqueEmail();
        String emailB = uniqueEmail();
        String tempA = createCustomer(emailA).temporaryPassword();
        createCustomer(emailB);
        Map<String, Object> bBefore = row(emailB);
        MockHttpSession sessionA = (MockHttpSession) login(emailA, tempA).getRequest().getSession(false);

        assertThat(change(sessionA, tempA, NEW).getResponse().getStatus()).isEqualTo(200);

        assertThat(row(emailB)).isEqualTo(bBefore);
    }

    @Test
    void oneOfTwoConcurrentChangesWinsAndTheOtherIsRejected() throws Exception {
        String email = uniqueEmail();
        CustomerCreationResponse created = createCustomer(email);
        String temporary = created.temporaryPassword();
        UUID userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        AuthenticatedUser caller = new AuthenticatedUser(userId, created.customerId(), email, "Sample Customer", null, true, true);
        String[] candidates = {"First-Candidate-Passw0rd-1", "Second-Candidate-Passw0rd-2"};

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier startTogether = new CyclicBarrier(2);
        List<Future<String>> outcomes = new ArrayList<>();
        for (String candidate : candidates) {
            outcomes.add(pool.submit(() -> {
                startTogether.await();
                try {
                    passwordChangeService.changePassword(caller,
                            new ChangePasswordRequest(temporary, candidate, candidate), "10.0.0." + candidate.length());
                    return candidate;
                } catch (RequestValidationException | ConflictException lostTheRace) {
                    return null;
                }
            }));
        }
        List<String> winners = new ArrayList<>();
        for (Future<String> outcome : outcomes) {
            String winner = outcome.get(60, TimeUnit.SECONDS);
            if (winner != null) {
                winners.add(winner);
            }
        }
        pool.shutdown();

        assertThat(winners).hasSize(1);
        assertThat(passwordEncoder.matches(winners.get(0), (String) row(email).get("password_hash"))).isTrue();
        Timestamp changedAt = (Timestamp) row(email).get("password_changed_at");
        assertThat(changedAt).isNotNull();
    }
}
