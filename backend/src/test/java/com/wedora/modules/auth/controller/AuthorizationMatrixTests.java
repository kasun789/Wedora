package com.wedora.modules.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wedora.common.api.ApiPaths;
import com.wedora.modules.customer.dto.CreateCustomerRequest;
import com.wedora.modules.customer.dto.CustomerCreationResponse;
import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.entity.TenantStatus;
import com.wedora.modules.customer.entity.UserRole;
import com.wedora.modules.customer.service.CustomerAccountService;
import com.wedora.modules.customer.service.UserAccountDirectory;
import com.wedora.support.FakeAccountDirectory;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The authorisation matrix end to end, through the real Spring Security chain with the account lookup faked (no
 * database): who may call which class of endpoint, deny-by-default, privilege-escalation attempts, CSRF/CORS/session
 * behaviour. PostgreSQL behaviour is covered by AuthorizationIntegrationTests.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthorizationMatrixTests {

    private static final String LOGIN = ApiPaths.V1 + "/auth/login";
    private static final String LOGOUT = ApiPaths.V1 + "/auth/logout";
    private static final String ME = ApiPaths.V1 + "/auth/me";
    private static final String CHANGE_PASSWORD = ApiPaths.V1 + "/auth/change-password";
    private static final String ADMIN_CUSTOMERS = ApiPaths.ADMIN + "/customers";
    private static final String CUSTOMER_PING = ApiPaths.V1 + "/customer-test/ping";
    private static final String PASSWORD = "Correct-Horse-9!";
    private static final String NEW_PASSWORD = "Brand-New-Passw0rd-456";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String CREATE_BODY =
            "{\"fullName\":\"Sample Customer\",\"email\":\"new.customer@example.com\",\"phoneNumber\":\"+94771234567\"}";

    /** Stands in for ordinary customer functionality that later tickets add. Exists only in test sources. */
    @TestConfiguration
    @RestController
    @RequestMapping(ApiPaths.V1 + "/customer-test")
    static class CustomerOnlyController {

        @GetMapping("/ping")
        public String ping() {
            return "pong";
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private UserAccountDirectory directory;

    @MockitoBean
    private CustomerAccountService customerAccountService;

    private final Map<UUID, UserAccountSnapshot> accounts = new ConcurrentHashMap<>();

    @BeforeEach
    void installAccountStore() {
        accounts.clear();
        FakeAccountDirectory.install(directory, accounts);
        when(customerAccountService.createCustomerAccount(any(), any())).thenReturn(new CustomerCreationResponse(
                UUID.randomUUID(), "Sample Customer", "new.customer@example.com", "+94771234567", "ACTIVE", true,
                "Generated-Temp-1", Instant.now()));
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private UserAccountSnapshot addCustomer(String email, boolean mustChangePassword) {
        UserAccountSnapshot account = new UserAccountSnapshot(UUID.randomUUID(), UUID.randomUUID(), email, "Customer",
                passwordEncoder.encode(PASSWORD), UserRole.CUSTOMER, true, TenantStatus.ACTIVE, mustChangePassword);
        accounts.put(account.userId(), account);
        return account;
    }

    private UserAccountSnapshot addAdmin(String email, boolean mustChangePassword) {
        UserAccountSnapshot account = new UserAccountSnapshot(UUID.randomUUID(), null, email, "Administrator",
                passwordEncoder.encode(PASSWORD), UserRole.ADMIN, true, null, mustChangePassword);
        accounts.put(account.userId(), account);
        return account;
    }

    private MvcResult login(String email, String extraJson) throws Exception {
        return mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"" + extraJson + "}")).andReturn();
    }

    private MockHttpSession loggedIn(String email) throws Exception {
        MvcResult result = login(email, "");
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    // ---- administrators can authenticate and use admin APIs ----

    @Test
    void administratorsLogInWithTheAdminRoleAndAreNotPutInTheFirstLoginRestriction() throws Exception {
        String email = uniqueEmail("admin");
        UserAccountSnapshot admin = addAdmin(email, true);

        mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(admin.userId().toString()))
                .andExpect(jsonPath("$.data.role").value("ADMIN"))
                .andExpect(jsonPath("$.data.customerId").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.data.mustChangePassword").value(false))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
    }

    @Test
    void anAdministratorCanCreateCustomersAndIsRecordedAsTheCreator() throws Exception {
        String email = uniqueEmail("admin");
        UserAccountSnapshot admin = addAdmin(email, false);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(post(ADMIN_CUSTOMERS).with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.accountStatus").value("ACTIVE"));

        // The creating administrator comes from the session, never from the request.
        verify(customerAccountService).createCustomerAccount(any(CreateCustomerRequest.class), eq(admin.userId()));
    }

    @Test
    void adminsGetTheSameCurrentUserEndpointAndCanLogOut() throws Exception {
        String email = uniqueEmail("admin");
        addAdmin(email, false);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(get(ME).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("ADMIN"));
        mockMvc.perform(post(LOGOUT).with(csrf()).session(session)).andExpect(status().isNoContent());

        assertThat(session.isInvalid()).isTrue();
        mockMvc.perform(get(ME).session(session)).andExpect(status().isUnauthorized());
    }

    // ---- role separation ----

    @Test
    void customersCannotUseAdministratorEndpoints() throws Exception {
        String email = uniqueEmail("customer");
        addCustomer(email, false);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(post(ADMIN_CUSTOMERS).with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON));
        mockMvc.perform(get(ApiPaths.ADMIN + "/anything").session(session)).andExpect(status().isForbidden());
        verify(customerAccountService, never()).createCustomerAccount(any(), any());
    }

    @Test
    void restrictedFirstLoginCustomersAreAlsoRefusedOnAdministratorEndpoints() throws Exception {
        String email = uniqueEmail("customer");
        addCustomer(email, true);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(post(ADMIN_CUSTOMERS).with(csrf()).session(session)
                .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY)).andExpect(status().isForbidden());
    }

    @Test
    void administratorsCannotUseCustomerEndpointsOrTheCustomerPasswordChange() throws Exception {
        String email = uniqueEmail("admin");
        addAdmin(email, false);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(get(CUSTOMER_PING).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post(CHANGE_PASSWORD).with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD
                                + "\",\"confirmPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void customersReachCustomerEndpointsAndUnauthenticatedUsersDoNot() throws Exception {
        String email = uniqueEmail("customer");
        addCustomer(email, false);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(get(CUSTOMER_PING).session(session)).andExpect(status().isOk()).andExpect(content().string("pong"));
        mockMvc.perform(get(CUSTOMER_PING)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(ADMIN_CUSTOMERS).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isUnauthorized());
    }

    // ---- deny by default ----

    @Test
    void anythingNotExplicitlyAllowedIsDeniedForEveryone() throws Exception {
        String customerEmail = uniqueEmail("customer");
        String adminEmail = uniqueEmail("admin");
        addCustomer(customerEmail, false);
        addAdmin(adminEmail, false);
        MockHttpSession customer = loggedIn(customerEmail);
        MockHttpSession admin = loggedIn(adminEmail);

        for (String path : new String[] {"/something-else", "/internal/metrics", "/api/v2/customers", "/actuator/env", "/actuator/beans"}) {
            mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
            mockMvc.perform(get(path).session(customer)).andExpect(status().isForbidden());
            mockMvc.perform(get(path).session(admin)).andExpect(status().isForbidden());
        }
    }

    @Test
    void unknownVersionedPathsRequireTheRightRoleBeforeAnythingElse() throws Exception {
        String customerEmail = uniqueEmail("customer");
        addCustomer(customerEmail, false);
        MockHttpSession customer = loggedIn(customerEmail);

        mockMvc.perform(get(ApiPaths.V1 + "/no-such-resource")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(ApiPaths.ADMIN + "/no-such-resource")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(ApiPaths.ADMIN + "/no-such-resource").session(customer)).andExpect(status().isForbidden());
    }

    @Test
    void publicEndpointsStayPublicAndExposeNothingPrivate() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        mockMvc.perform(get(ApiPaths.V1 + "/auth/csrf")).andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    }

    // ---- error format ----

    @Test
    void authorisationFailuresArePlainProblemDetailsWithoutInternals() throws Exception {
        String email = uniqueEmail("customer");
        addCustomer(email, false);
        MockHttpSession session = loggedIn(email);

        MvcResult unauthenticated = mockMvc.perform(get(ADMIN_CUSTOMERS))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.instance").value(ADMIN_CUSTOMERS))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andReturn();
        MvcResult forbidden = mockMvc.perform(get(ADMIN_CUSTOMERS).session(session))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andReturn();

        for (MvcResult result : new MvcResult[] {unauthenticated, forbidden}) {
            assertThat(result.getResponse().getContentAsString())
                    .doesNotContain("Exception").doesNotContain("springframework").doesNotContain("ROLE_")
                    .doesNotContain("at com.wedora").doesNotContain("JSESSIONID").doesNotContain("WEDORA_SESSION");
        }
    }

    @Test
    void inactiveOrMalformedAdministratorAccountsFailLikeAnyOtherBadLogin() throws Exception {
        String inactiveEmail = uniqueEmail("admin");
        UserAccountSnapshot active = addAdmin(inactiveEmail, false);
        accounts.put(active.userId(), new UserAccountSnapshot(active.userId(), null, inactiveEmail, "Administrator",
                active.passwordHash(), UserRole.ADMIN, false, null, false));
        String tenantAdminEmail = uniqueEmail("admin");
        UserAccountSnapshot invalid = new UserAccountSnapshot(UUID.randomUUID(), UUID.randomUUID(), tenantAdminEmail,
                "Administrator", passwordEncoder.encode(PASSWORD), UserRole.ADMIN, true, TenantStatus.ACTIVE, false);
        accounts.put(invalid.userId(), invalid);

        MvcResult inactive = login(inactiveEmail, "");
        MvcResult withTenant = login(tenantAdminEmail, "");
        MvcResult unknown = login(uniqueEmail("nobody"), "");

        for (MvcResult result : new MvcResult[] {inactive, withTenant, unknown}) {
            assertThat(result.getResponse().getStatus()).isEqualTo(401);
            assertThat(result.getResponse().getContentAsString()).contains("Invalid email or password.");
            assertThat(result.getRequest().getSession(false)).isNull();
        }
    }

    // ---- privilege escalation ----

    @Test
    void aCustomerCannotBecomeAnAdministratorByNamingARoleInTheLoginRequest() throws Exception {
        String email = uniqueEmail("customer");
        addCustomer(email, false);

        MvcResult result = login(email, ",\"role\":\"ADMIN\",\"roles\":[\"ADMIN\"],\"authorities\":[\"ROLE_ADMIN\"]");

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        mockMvc.perform(get(ME).session(session)).andExpect(jsonPath("$.data.role").value("CUSTOMER"));
        mockMvc.perform(get(ADMIN_CUSTOMERS).session(session)).andExpect(status().isForbidden());
    }

    @Test
    void aCustomerCannotBecomeAnAdministratorByNamingARoleWhenChangingThePassword() throws Exception {
        String email = uniqueEmail("customer");
        addCustomer(email, true);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(post(CHANGE_PASSWORD).with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD
                                + "\",\"confirmPassword\":\"" + NEW_PASSWORD + "\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("CUSTOMER"));

        mockMvc.perform(get(ME).session(session)).andExpect(jsonPath("$.data.role").value("CUSTOMER"));
        mockMvc.perform(get(ADMIN_CUSTOMERS).session(session)).andExpect(status().isForbidden());
    }

    @Test
    void aCustomerCannotAskAnAdministratorEndpointToCreateAnAdministrator() throws Exception {
        String email = uniqueEmail("customer");
        addCustomer(email, false);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(post(ADMIN_CUSTOMERS).with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"X\",\"email\":\"x@example.com\",\"phoneNumber\":\"+94771234567\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
        verify(customerAccountService, never()).createCustomerAccount(any(), any());
    }

    @Test
    void thereIsNoRequestShapeThatCanSelectARoleWhenAnAdministratorProvisionsAnAccount() throws Exception {
        String email = uniqueEmail("admin");
        addAdmin(email, false);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(post(ADMIN_CUSTOMERS).with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\"X\",\"email\":\"x@example.com\",\"phoneNumber\":\"+94771234567\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateCustomerRequest> request = ArgumentCaptor.forClass(CreateCustomerRequest.class);
        verify(customerAccountService).createCustomerAccount(request.capture(), any());
        assertThat(CreateCustomerRequest.class.getRecordComponents()).extracting(RecordComponent::getName)
                .containsExactly("fullName", "email", "phoneNumber");
    }

    // ---- first login interplay ----

    @Test
    void restrictedCustomersGetNormalCustomerAccessAfterChangingThePassword() throws Exception {
        String email = uniqueEmail("customer");
        addCustomer(email, true);
        MockHttpSession session = loggedIn(email);
        mockMvc.perform(get(CUSTOMER_PING).session(session)).andExpect(status().isForbidden());

        mockMvc.perform(post(CHANGE_PASSWORD).with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD
                                + "\",\"confirmPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get(CUSTOMER_PING).session(session)).andExpect(status().isOk());
        mockMvc.perform(get(ADMIN_CUSTOMERS).session(session)).andExpect(status().isForbidden());
    }

    // ---- CSRF, CORS, sessions are unchanged ----

    @Test
    void csrfProtectionStillAppliesToAdministratorRequests() throws Exception {
        String email = uniqueEmail("admin");
        addAdmin(email, false);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(post(ADMIN_CUSTOMERS).session(session).contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Invalid or missing CSRF token."));
        mockMvc.perform(post(ADMIN_CUSTOMERS).with(csrf().useInvalidToken()).session(session)
                .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY)).andExpect(status().isForbidden());
        verify(customerAccountService, never()).createCustomerAccount(any(), any());
    }

    @Test
    void corsOnAdministratorPathsKeepsTheSameRules() throws Exception {
        mockMvc.perform(options(ADMIN_CUSTOMERS).header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type,x-xsrf-token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
        mockMvc.perform(options(ADMIN_CUSTOMERS).header("Origin", "https://evil.example")
                .header("Access-Control-Request-Method", "POST")).andExpect(status().isForbidden());
    }
}
