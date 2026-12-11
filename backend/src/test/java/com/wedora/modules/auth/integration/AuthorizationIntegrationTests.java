package com.wedora.modules.auth.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wedora.common.api.ApiPaths;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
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
 * RBAC against a real PostgreSQL 16 (Testcontainers; requires Docker, skipped without it). The administrator is inserted
 * with SQL, exactly as operations would provision one (there is deliberately no API or bootstrap credential for that).
 * Everything else goes through the real HTTP security chain and the real provisioning service.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class AuthorizationIntegrationTests {

    private static final String ADMIN_PASSWORD = "Admin-Password-Operations-1";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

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

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    /** Provisions an administrator the way operations does: SQL with a BCrypt hash. */
    private UUID provisionAdmin(String email, boolean active) {
        return jdbc.queryForObject("INSERT INTO users (role, full_name, email, password_hash, must_change_password, is_active) "
                        + "VALUES ('ADMIN', 'Administrator', ?, ?, true, ?) RETURNING id",
                UUID.class, email, passwordEncoder.encode(ADMIN_PASSWORD), active);
    }

    private MvcResult login(String email, String password) throws Exception {
        return mockMvc.perform(post(ApiPaths.V1 + "/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")).andReturn();
    }

    private MockHttpSession session(MvcResult login) {
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private MvcResult createCustomer(MockHttpSession adminSession, String email) throws Exception {
        return mockMvc.perform(post(ApiPaths.ADMIN + "/customers").with(csrf()).session(adminSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\"Sample Customer\",\"email\":\"" + email + "\",\"phoneNumber\":\"0771234567\"}")).andReturn();
    }

    @Test
    void anAdministratorProvisionedByOperationsLogsInAsAdminEvenWithTheDefaultFirstLoginFlag() throws Exception {
        String email = uniqueEmail("admin");
        UUID adminId = provisionAdmin(email, true);

        MvcResult result = login(email, ADMIN_PASSWORD);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        mockMvc.perform(get(ApiPaths.V1 + "/auth/me").session(session(result)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(adminId.toString()))
                .andExpect(jsonPath("$.data.role").value("ADMIN"))
                .andExpect(jsonPath("$.data.mustChangePassword").value(false));
        assertThat(jdbc.queryForObject("SELECT last_login_at FROM users WHERE id = ?", Object.class, adminId)).isNotNull();
    }

    @Test
    void inactiveAdministratorsCannotLogIn() throws Exception {
        String email = uniqueEmail("admin");
        provisionAdmin(email, false);

        assertThat(login(email, ADMIN_PASSWORD).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void anAdministratorCreatesACustomerWhoCanThenLogInButIsOnlyACustomer() throws Exception {
        String adminEmail = uniqueEmail("admin");
        UUID adminId = provisionAdmin(adminEmail, true);
        MockHttpSession adminSession = session(login(adminEmail, ADMIN_PASSWORD));
        String customerEmail = uniqueEmail("customer");

        MvcResult created = createCustomer(adminSession, customerEmail);

        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        String temporaryPassword = JsonPath.read(created.getResponse().getContentAsString(), "$.data.temporaryPassword");
        Map<String, Object> row = jdbc.queryForMap("SELECT role, created_by, tenant_id FROM users WHERE email = ?", customerEmail);
        assertThat(row.get("role")).isEqualTo("CUSTOMER");
        assertThat(row.get("created_by")).isEqualTo(adminId);
        assertThat(jdbc.queryForObject("SELECT created_by FROM tenants WHERE id = ?", UUID.class, row.get("tenant_id"))).isEqualTo(adminId);

        MvcResult customerLogin = login(customerEmail, temporaryPassword);
        assertThat(customerLogin.getResponse().getStatus()).isEqualTo(200);
        MockHttpSession customerSession = session(customerLogin);
        mockMvc.perform(get(ApiPaths.V1 + "/auth/me").session(customerSession))
                .andExpect(jsonPath("$.data.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.data.mustChangePassword").value(true));
        mockMvc.perform(post(ApiPaths.ADMIN + "/customers").with(csrf()).session(customerSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void duplicateCustomerEmailsStillConflictWhenCreatedThroughTheSecuredEndpoint() throws Exception {
        String adminEmail = uniqueEmail("admin");
        provisionAdmin(adminEmail, true);
        MockHttpSession adminSession = session(login(adminEmail, ADMIN_PASSWORD));
        String customerEmail = uniqueEmail("customer");

        assertThat(createCustomer(adminSession, customerEmail).getResponse().getStatus()).isEqualTo(201);
        assertThat(createCustomer(adminSession, customerEmail).getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void administratorsAreRefusedOnCustomerEndpointsAndCustomersOnAdministratorEndpoints() throws Exception {
        String adminEmail = uniqueEmail("admin");
        provisionAdmin(adminEmail, true);
        MockHttpSession adminSession = session(login(adminEmail, ADMIN_PASSWORD));

        mockMvc.perform(get(ApiPaths.V1 + "/any-customer-resource").session(adminSession)).andExpect(status().isForbidden());
        mockMvc.perform(get(ApiPaths.V1 + "/any-customer-resource")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(ApiPaths.ADMIN + "/anything")).andExpect(status().isUnauthorized());
    }

    @Test
    void theDatabaseItselfKeepsRolesAndTenantsConsistent() {
        UUID tenantId = jdbc.queryForObject("INSERT INTO tenants DEFAULT VALUES RETURNING id", UUID.class);

        assertThatThrownBy(() -> jdbc.update("INSERT INTO users (role, tenant_id, full_name, email, password_hash) "
                + "VALUES ('ADMIN', ?, 'A', ?, 'h')", tenantId, uniqueEmail("a")))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_users__role_tenant");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO users (role, full_name, email, password_hash) "
                + "VALUES ('CUSTOMER', 'C', ?, 'h')", uniqueEmail("c")))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_users__role_tenant");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO users (role, tenant_id, full_name, email, password_hash) "
                + "VALUES ('SUPERUSER', ?, 'C', ?, 'h')", tenantId, uniqueEmail("s")))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_users__role");
    }

    @Test
    void everyAccountProvisionedThroughTheServiceHoldsExactlyTheCustomerRole() throws Exception {
        String adminEmail = uniqueEmail("admin");
        provisionAdmin(adminEmail, true);
        MockHttpSession adminSession = session(login(adminEmail, ADMIN_PASSWORD));
        createCustomer(adminSession, uniqueEmail("customer"));
        createCustomer(adminSession, uniqueEmail("customer"));

        List<String> roles = jdbc.queryForList("SELECT role FROM users WHERE created_by IS NOT NULL", String.class);

        assertThat(roles).hasSize(2).containsOnly("CUSTOMER");
    }
}
