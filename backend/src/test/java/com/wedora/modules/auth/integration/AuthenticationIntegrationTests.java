package com.wedora.modules.auth.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wedora.common.api.ApiPaths;
import com.wedora.modules.customer.dto.CreateCustomerRequest;
import com.wedora.modules.customer.dto.CustomerCreationResponse;
import com.wedora.modules.customer.service.CustomerAccountService;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Login against a real PostgreSQL 16 (Testcontainers; requires Docker, skipped without it): accounts are created by the
 * real WED-004 provisioning service, so the generated temporary password is the one used to log in.
 * Starting the context also proves that migrations V1 and V2 apply and that Hibernate's schema validation passes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class AuthenticationIntegrationTests {

    private static final String LOGIN = ApiPaths.V1 + "/auth/login";
    private static final String ME = ApiPaths.V1 + "/auth/me";
    private static final String LOGOUT = ApiPaths.V1 + "/auth/logout";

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
        return mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")).andReturn();
    }

    private Timestamp lastLogin(String email) {
        return jdbc.queryForObject("SELECT last_login_at FROM users WHERE email = ?", Timestamp.class, email);
    }

    @Test
    void migrationsApplyAndTheLastLoginColumnExists() {
        List<String> versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class);
        Integer column = jdbc.queryForObject("SELECT count(*) FROM information_schema.columns "
                + "WHERE table_name = 'users' AND column_name = 'last_login_at'", Integer.class);

        assertThat(versions).contains("1", "2");
        assertThat(column).isEqualTo(1);
    }

    @Test
    void aProvisionedCustomerLogsInWithTheGeneratedTemporaryPassword() throws Exception {
        String email = uniqueEmail();
        CustomerCreationResponse created = createCustomer(email);
        assertThat(lastLogin(email)).isNull();

        MvcResult result = login(email, created.temporaryPassword());

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        mockMvc.perform(get(ME).session((MockHttpSession) result.getRequest().getSession(false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.customerId").value(created.customerId().toString()))
                .andExpect(jsonPath("$.data.mustChangePassword").value(true))
                .andExpect(jsonPath("$.data.email").value(email));
        assertThat(lastLogin(email)).isNotNull();
    }

    @Test
    void loginIsCaseInsensitiveForTheEmailAddress() throws Exception {
        String email = uniqueEmail();
        CustomerCreationResponse created = createCustomer(email);

        assertThat(login(email.toUpperCase(), created.temporaryPassword()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void lastLoginIsUpdatedOnEverySuccessfulLoginAndNeverOnFailure() throws Exception {
        String email = uniqueEmail();
        CustomerCreationResponse created = createCustomer(email);

        assertThat(login(email, "wrong-password").getResponse().getStatus()).isEqualTo(401);
        assertThat(lastLogin(email)).isNull();

        login(email, created.temporaryPassword());
        Timestamp first = lastLogin(email);
        Thread.sleep(20);
        login(email, created.temporaryPassword());
        Timestamp second = lastLogin(email);

        assertThat(second).isAfter(first);
    }

    @Test
    void suspendedTenantsAndDeactivatedUsersCannotLogInEvenWithTheCorrectPassword() throws Exception {
        String suspended = uniqueEmail();
        CustomerCreationResponse suspendedAccount = createCustomer(suspended);
        jdbc.update("UPDATE tenants SET status = 'SUSPENDED' WHERE id = ?", suspendedAccount.customerId());

        String deactivated = uniqueEmail();
        CustomerCreationResponse deactivatedAccount = createCustomer(deactivated);
        jdbc.update("UPDATE users SET is_active = false WHERE email = ?", deactivated);

        MvcResult suspendedResult = login(suspended, suspendedAccount.temporaryPassword());
        MvcResult deactivatedResult = login(deactivated, deactivatedAccount.temporaryPassword());

        assertThat(suspendedResult.getResponse().getStatus()).isEqualTo(401);
        assertThat(deactivatedResult.getResponse().getStatus()).isEqualTo(401);
        assertThat(withoutTimestamp(suspendedResult)).isEqualTo(withoutTimestamp(deactivatedResult));
        assertThat(lastLogin(suspended)).isNull();
        assertThat(lastLogin(deactivated)).isNull();

        jdbc.update("UPDATE tenants SET status = 'ACTIVE' WHERE id = ?", suspendedAccount.customerId());
        assertThat(login(suspended, suspendedAccount.temporaryPassword()).getResponse().getStatus()).isEqualTo(200);
    }

    /** Responses must be indistinguishable; only the time of the response may differ. */
    private static String withoutTimestamp(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString().replaceAll("\"timestamp\":\"[^\"]*\"", "");
    }

    @Test
    void eachCustomerSeesOnlyTheirOwnIdentityAndTenant() throws Exception {
        String emailA = uniqueEmail();
        String emailB = uniqueEmail();
        CustomerCreationResponse a = createCustomer(emailA);
        CustomerCreationResponse b = createCustomer(emailB);
        MockHttpSession sessionA = (MockHttpSession) login(emailA, a.temporaryPassword()).getRequest().getSession(false);
        MockHttpSession sessionB = (MockHttpSession) login(emailB, b.temporaryPassword()).getRequest().getSession(false);

        assertThat(a.customerId()).isNotEqualTo(b.customerId());
        mockMvc.perform(get(ME).session(sessionA).param("tenantId", b.customerId().toString()))
                .andExpect(jsonPath("$.data.customerId").value(a.customerId().toString()))
                .andExpect(jsonPath("$.data.email").value(emailA));
        mockMvc.perform(get(ME).session(sessionB))
                .andExpect(jsonPath("$.data.customerId").value(b.customerId().toString()))
                .andExpect(jsonPath("$.data.email").value(emailB));
    }

    @Test
    void logoutEndsTheSessionAndAPreviousSessionCannotBeUsedAgain() throws Exception {
        String email = uniqueEmail();
        CustomerCreationResponse created = createCustomer(email);
        MockHttpSession session = (MockHttpSession) login(email, created.temporaryPassword()).getRequest().getSession(false);

        mockMvc.perform(post(LOGOUT).with(csrf()).session(session)).andExpect(status().isNoContent());

        mockMvc.perform(get(ME).session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void provisionedPasswordsAreStoredOnlyAsHashes() {
        String email = uniqueEmail();
        CustomerCreationResponse created = createCustomer(email);

        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);

        assertThat(hash).startsWith("{bcrypt}").doesNotContain(created.temporaryPassword());
    }
}
