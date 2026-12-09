package com.wedora.modules.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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

import com.jayway.jsonpath.JsonPath;
import com.wedora.common.api.ApiPaths;
import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.entity.TenantStatus;
import com.wedora.modules.customer.entity.UserRole;
import com.wedora.modules.customer.service.CustomerAccountService;
import com.wedora.modules.customer.service.UserAccountDirectory;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.core.env.Environment;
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
 * The real Spring Security filter chain (CSRF, sessions, authorisation, CORS) with the account lookup mocked,
 * so no database is needed. Real PostgreSQL behaviour is covered by AuthenticationIntegrationTests.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthenticationFlowTests {

    private static final String LOGIN = ApiPaths.V1 + "/auth/login";
    private static final String LOGOUT = ApiPaths.V1 + "/auth/logout";
    private static final String ME = ApiPaths.V1 + "/auth/me";
    private static final String PING = ApiPaths.V1 + "/customer-test/ping";
    private static final String PASSWORD = "Correct-Horse-9!";
    private static final String PROBLEM_JSON = "application/problem+json";

    /** Stands in for the ordinary customer functionality that later tickets add. Exists only in test sources. */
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

    @Autowired
    private Environment env;

    @MockitoBean
    private UserAccountDirectory directory;

    @MockitoBean
    private CustomerAccountService customerAccountService;

    private UserAccountSnapshot givenCustomer(String email, boolean mustChangePassword) {
        UserAccountSnapshot account = new UserAccountSnapshot(UUID.randomUUID(), UUID.randomUUID(), email,
                "Sample Customer", passwordEncoder.encode(PASSWORD), UserRole.CUSTOMER, true, TenantStatus.ACTIVE,
                mustChangePassword);
        when(directory.findByEmail(email)).thenReturn(Optional.of(account));
        return account;
    }

    private static String uniqueEmail() {
        return "customer-" + UUID.randomUUID() + "@example.com";
    }

    private static String credentials(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private MvcResult login(String email, String password) throws Exception {
        return mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(credentials(email, password))).andReturn();
    }

    private MockHttpSession loggedInSession(String email) throws Exception {
        MvcResult result = login(email, PASSWORD);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    // ---- login ----

    @Test
    void loginReturnsSafeAccountInformationAndStartsASession() throws Exception {
        String email = uniqueEmail();
        UserAccountSnapshot account = givenCustomer(email, false);

        MvcResult result = mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(email.toUpperCase(), PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.data.userId").value(account.userId().toString()))
                .andExpect(jsonPath("$.data.customerId").value(account.tenantId().toString()))
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.fullName").value("Sample Customer"))
                .andExpect(jsonPath("$.data.accountStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.mustChangePassword").value(false))
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist())
                .andReturn();

        assertThat(result.getRequest().getSession(false)).isNotNull();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(PASSWORD).doesNotContain("{bcrypt}");
        verify(directory).recordSuccessfulLogin(eq(account.userId()), any());
    }

    @Test
    void allCredentialFailuresLookIdentical() throws Exception {
        String known = uniqueEmail();
        givenCustomer(known, false);
        String suspended = uniqueEmail();
        when(directory.findByEmail(suspended)).thenReturn(Optional.of(new UserAccountSnapshot(UUID.randomUUID(),
                UUID.randomUUID(), suspended, "Name", passwordEncoder.encode(PASSWORD), UserRole.CUSTOMER, true,
                TenantStatus.SUSPENDED, false)));
        String inactive = uniqueEmail();
        when(directory.findByEmail(inactive)).thenReturn(Optional.of(new UserAccountSnapshot(UUID.randomUUID(),
                UUID.randomUUID(), inactive, "Name", passwordEncoder.encode(PASSWORD), UserRole.CUSTOMER, false,
                TenantStatus.ACTIVE, false)));

        MvcResult wrongPassword = login(known, "wrong-password");
        MvcResult unknownAccount = login(uniqueEmail(), PASSWORD);
        MvcResult suspendedTenant = login(suspended, PASSWORD);
        MvcResult inactiveUser = login(inactive, PASSWORD);

        Set<String> signatures = new HashSet<>();
        for (MvcResult result : new MvcResult[] {wrongPassword, unknownAccount, suspendedTenant, inactiveUser}) {
            assertThat(result.getResponse().getStatus()).isEqualTo(401);
            assertThat(result.getResponse().getContentType()).startsWith(PROBLEM_JSON);
            assertThat(result.getRequest().getSession(false)).isNull();
            String body = result.getResponse().getContentAsString();
            signatures.add(JsonPath.<Integer>read(body, "$.status") + "|" + JsonPath.<String>read(body, "$.title")
                    + "|" + JsonPath.<String>read(body, "$.detail"));
            assertThat(body).doesNotContain("{bcrypt}").doesNotContain("SUSPENDED").doesNotContain("inactive");
        }
        assertThat(signatures).containsExactly("401|Unauthorized|Invalid email or password.");
    }

    @Test
    void loginValidatesTheRequestBody() throws Exception {
        mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'email')].message").value("Email is required."));
        mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"a@b.co\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'password')].message").value("Password is required."));
        mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(2));
        mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{ not json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON));
    }

    @Test
    void loginRequiresACsrfToken() throws Exception {
        mockMvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON).content(credentials(uniqueEmail(), PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Invalid or missing CSRF token."));
        mockMvc.perform(post(LOGIN).with(csrf().useInvalidToken()).contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(uniqueEmail(), PASSWORD)))
                .andExpect(status().isForbidden());
    }

    @Test
    void csrfEndpointIssuesATokenAndCookieWithoutCreatingASession() throws Exception {
        MvcResult result = mockMvc.perform(get(ApiPaths.V1 + "/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.headerName").value("X-XSRF-TOKEN"))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("XSRF-TOKEN=")))
                .andReturn();

        assertThat(result.getRequest().getSession(false)).isNull();
    }

    // ---- current user ----

    @Test
    void meRequiresAuthentication() throws Exception {
        MvcResult result = mockMvc.perform(get(ME))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andReturn();

        assertThat(result.getRequest().getSession(false)).isNull();
    }

    @Test
    void meReturnsTheLoggedInUserTakenFromTheSession() throws Exception {
        String email = uniqueEmail();
        UserAccountSnapshot account = givenCustomer(email, false);
        MockHttpSession session = loggedInSession(email);

        mockMvc.perform(get(ME).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(account.userId().toString()))
                .andExpect(jsonPath("$.data.customerId").value(account.tenantId().toString()))
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.mustChangePassword").value(false))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist());
    }

    @Test
    void customersCannotObtainAnotherCustomersIdentityOrTenant() throws Exception {
        String emailA = uniqueEmail();
        String emailB = uniqueEmail();
        UserAccountSnapshot a = givenCustomer(emailA, false);
        UserAccountSnapshot b = givenCustomer(emailB, false);
        MockHttpSession sessionA = loggedInSession(emailA);
        MockHttpSession sessionB = loggedInSession(emailB);

        mockMvc.perform(get(ME).session(sessionA)
                        .param("userId", b.userId().toString()).param("tenantId", b.tenantId().toString())
                        .param("customerId", b.tenantId().toString())
                        .header("X-Tenant-Id", b.tenantId().toString()).header("X-User-Id", b.userId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(a.userId().toString()))
                .andExpect(jsonPath("$.data.customerId").value(a.tenantId().toString()));
        mockMvc.perform(get(ME).session(sessionB))
                .andExpect(jsonPath("$.data.userId").value(b.userId().toString()))
                .andExpect(jsonPath("$.data.customerId").value(b.tenantId().toString()));
    }

    // ---- logout ----

    @Test
    void logoutInvalidatesTheSessionAndItCannotBeReused() throws Exception {
        String email = uniqueEmail();
        givenCustomer(email, false);
        MockHttpSession session = loggedInSession(email);
        mockMvc.perform(get(ME).session(session)).andExpect(status().isOk());

        mockMvc.perform(post(LOGOUT).with(csrf()).session(session)).andExpect(status().isNoContent());

        assertThat(session.isInvalid()).isTrue();
        mockMvc.perform(get(ME).session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutIsIdempotent() throws Exception {
        mockMvc.perform(post(LOGOUT).with(csrf())).andExpect(status().isNoContent());
        mockMvc.perform(post(LOGOUT).with(csrf()).session(new MockHttpSession())).andExpect(status().isNoContent());
    }

    @Test
    void logoutRequiresACsrfTokenAndLeavesTheSessionIntactWithout() throws Exception {
        String email = uniqueEmail();
        givenCustomer(email, false);
        MockHttpSession session = loggedInSession(email);

        mockMvc.perform(post(LOGOUT).session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Invalid or missing CSRF token."));

        assertThat(session.isInvalid()).isFalse();
        mockMvc.perform(get(ME).session(session)).andExpect(status().isOk());
    }

    @Test
    void logoutByGetIsNotAccepted() throws Exception {
        String email = uniqueEmail();
        givenCustomer(email, false);
        MockHttpSession session = loggedInSession(email);

        mockMvc.perform(get(LOGOUT).session(session)).andExpect(status().is4xxClientError());

        assertThat(session.isInvalid()).isFalse();
    }

    // ---- temporary password restriction ----

    @Test
    void temporaryPasswordAccountsGetARestrictedSession() throws Exception {
        String email = uniqueEmail();
        givenCustomer(email, true);

        MvcResult result = mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(email, PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mustChangePassword").value(true))
                .andReturn();
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);

        mockMvc.perform(get(ME).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mustChangePassword").value(true));
        mockMvc.perform(get(PING).session(session))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON));
    }

    @Test
    void restrictedSessionsReachThePasswordChangeEndpointButNothingElse() throws Exception {
        String email = uniqueEmail();
        givenCustomer(email, true);
        MockHttpSession session = loggedInSession(email);

        // 400 (validation of an empty body) proves the authorisation rule let the request through.
        mockMvc.perform(post(ApiPaths.V1 + "/auth/change-password").with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(ApiPaths.V1 + "/auth/password").with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void fullyActivatedCustomersReachOrdinaryCustomerEndpointsAndAnonymousUsersDoNot() throws Exception {
        String email = uniqueEmail();
        givenCustomer(email, false);
        MockHttpSession session = loggedInSession(email);

        mockMvc.perform(get(PING).session(session)).andExpect(status().isOk()).andExpect(content().string("pong"));
        mockMvc.perform(get(PING)).andExpect(status().isUnauthorized());
    }

    // ---- authorisation boundaries ----

    @Test
    void adminEndpointsAreDeniedToAnonymousAndToCustomers() throws Exception {
        String email = uniqueEmail();
        givenCustomer(email, false);
        MockHttpSession session = loggedInSession(email);
        String body = "{\"fullName\":\"X\",\"email\":\"x@example.com\",\"phoneNumber\":\"+94771234567\"}";

        mockMvc.perform(post(ApiPaths.ADMIN + "/customers").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(ApiPaths.ADMIN + "/customers").with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        verifyNoCustomerCreated();
    }

    private void verifyNoCustomerCreated() {
        org.mockito.Mockito.verifyNoInteractions(customerAccountService);
    }

    @Test
    void thereIsNoPublicRegistration() throws Exception {
        for (String path : new String[] {ApiPaths.V1 + "/auth/register", ApiPaths.V1 + "/customers", ApiPaths.V1 + "/register"}) {
            mockMvc.perform(post(path).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"new@example.com\",\"password\":\"Whatever-1!\"}"))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ---- CORS with credentials ----

    @Test
    void corsAllowsCredentialsOnlyForConfiguredOrigins() throws Exception {
        mockMvc.perform(options(LOGIN).header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type,x-xsrf-token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        mockMvc.perform(options(LOGOUT).header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        mockMvc.perform(options(LOGIN).header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(ApiPaths.V1 + "/auth/csrf").header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden());
    }

    // ---- throttling ----

    @Test
    void repeatedFailuresAreThrottledEvenForTheCorrectPassword() throws Exception {
        String email = uniqueEmail();
        givenCustomer(email, false);
        for (int i = 0; i < 5; i++) {
            assertThat(login(email, "wrong-password").getResponse().getStatus()).isEqualTo(401);
        }

        mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(credentials(email, PASSWORD)))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.title").value("Too Many Requests"));

        String otherEmail = uniqueEmail();
        givenCustomer(otherEmail, false);
        assertThat(login(otherEmail, PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    // ---- configuration ----

    @Test
    void sessionCookieAndTimeoutAreConfiguredSecurely() {
        assertThat(env.getProperty("server.servlet.session.cookie.name")).isEqualTo("WEDORA_SESSION");
        assertThat(env.getProperty("server.servlet.session.cookie.http-only", Boolean.class)).isTrue();
        assertThat(env.getProperty("server.servlet.session.cookie.same-site")).isEqualTo("lax");
        assertThat(env.getProperty("server.servlet.session.tracking-modes")).isEqualTo("cookie");
        assertThat(env.getProperty("server.servlet.session.timeout")).isEqualTo("30m");
    }
}
