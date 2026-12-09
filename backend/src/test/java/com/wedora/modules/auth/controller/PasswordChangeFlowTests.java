package com.wedora.modules.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wedora.common.api.ApiPaths;
import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.entity.TenantStatus;
import com.wedora.modules.customer.entity.UserRole;
import com.wedora.modules.customer.service.CustomerAccountService;
import com.wedora.modules.customer.service.UserAccountDirectory;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
 * First-login password change through the real Spring Security chain (CSRF, sessions, authorisation, session registry).
 * The account store is replaced by a small stateful fake behind the mocked UserAccountDirectory, so a changed password
 * really changes what later logins see. No database is needed; PasswordChangeIntegrationTests covers PostgreSQL.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PasswordChangeFlowTests {

    private static final String LOGIN = ApiPaths.V1 + "/auth/login";
    private static final String ME = ApiPaths.V1 + "/auth/me";
    private static final String CHANGE = ApiPaths.V1 + "/auth/change-password";
    private static final String PING = ApiPaths.V1 + "/customer-test/ping";
    private static final String ADMIN_CUSTOMERS = ApiPaths.ADMIN + "/customers";
    private static final String TEMP = "Temp-Passw0rd-123";
    private static final String NEW = "Brand-New-Passw0rd-456";

    /** Stands in for ordinary customer functionality (dashboard, weddings, ...) that later tickets add. */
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
    void fakeAccountStore() {
        accounts.clear();
        when(directory.findByEmail(any())).thenAnswer(invocation -> accounts.values().stream()
                .filter(account -> account.email().equals(invocation.getArgument(0))).findFirst());
        when(directory.findById(any())).thenAnswer(invocation -> Optional.ofNullable(accounts.get(invocation.<UUID>getArgument(0))));
        when(directory.changePassword(any(), any(), any(), any())).thenAnswer(invocation -> {
            UUID id = invocation.getArgument(0);
            UserAccountSnapshot account = accounts.get(id);
            if (account == null || !account.passwordHash().equals(invocation.getArgument(1))) {
                return false;
            }
            accounts.put(id, new UserAccountSnapshot(account.userId(), account.tenantId(), account.email(),
                    account.fullName(), invocation.getArgument(2), account.role(), account.active(),
                    account.tenantStatus(), false));
            return true;
        });
    }

    private static String uniqueEmail() {
        return "customer-" + UUID.randomUUID() + "@example.com";
    }

    private UserAccountSnapshot addCustomer(String email, boolean mustChangePassword) {
        UserAccountSnapshot account = new UserAccountSnapshot(UUID.randomUUID(), UUID.randomUUID(), email,
                "Sample Customer", passwordEncoder.encode(TEMP), UserRole.CUSTOMER, true, TenantStatus.ACTIVE,
                mustChangePassword);
        accounts.put(account.userId(), account);
        return account;
    }

    private MvcResult login(String email, String password) throws Exception {
        return mockMvc.perform(post(LOGIN).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")).andReturn();
    }

    private MockHttpSession loggedIn(String email) throws Exception {
        MvcResult result = login(email, TEMP);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private static String body(String current, String newPassword, String confirm) {
        return "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + newPassword
                + "\",\"confirmPassword\":\"" + confirm + "\"}";
    }

    private MvcResult change(MockHttpSession session, String json) throws Exception {
        return mockMvc.perform(post(CHANGE).with(csrf()).session(session)
                .contentType(MediaType.APPLICATION_JSON).content(json)).andReturn();
    }

    // ---- the first-login workflow ----

    @Test
    void firstLoginCustomerIsRestrictedUntilThePasswordIsChangedAndThenRegainsAccessInTheSameSession() throws Exception {
        String email = uniqueEmail();
        UserAccountSnapshot account = addCustomer(email, true);
        MockHttpSession session = loggedIn(email);
        String sessionIdBefore = session.getId();

        mockMvc.perform(get(PING).session(session)).andExpect(status().isForbidden());

        MvcResult result = mockMvc.perform(post(CHANGE).with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(body(TEMP, NEW, NEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(account.userId().toString()))
                .andExpect(jsonPath("$.data.mustChangePassword").value(false))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist())
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain(TEMP).doesNotContain(NEW).doesNotContain("{bcrypt}");
        assertThat(session.getId()).as("session id changes after the credentials change").isNotEqualTo(sessionIdBefore);
        mockMvc.perform(get(PING).session(session)).andExpect(status().isOk()).andExpect(content().string("pong"));
        mockMvc.perform(get(ME).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mustChangePassword").value(false));

        UserAccountSnapshot stored = accounts.get(account.userId());
        assertThat(stored.mustChangePassword()).isFalse();
        assertThat(stored.passwordHash()).startsWith("{bcrypt}").doesNotContain(NEW);
        assertThat(passwordEncoder.matches(NEW, stored.passwordHash())).isTrue();
        verify(directory).changePassword(eq(account.userId()), eq(account.passwordHash()), any(), any());
    }

    @Test
    void theOldTemporaryPasswordStopsWorkingAndTheNewOneLogsInWithoutRestrictions() throws Exception {
        String email = uniqueEmail();
        addCustomer(email, true);
        MockHttpSession session = loggedIn(email);
        assertThat(change(session, body(TEMP, NEW, NEW)).getResponse().getStatus()).isEqualTo(200);

        assertThat(login(email, TEMP).getResponse().getStatus()).isEqualTo(401);

        MvcResult fresh = login(email, NEW);
        assertThat(fresh.getResponse().getStatus()).isEqualTo(200);
        assertThat(fresh.getResponse().getContentAsString()).contains("\"mustChangePassword\":false");
        mockMvc.perform(get(PING).session((MockHttpSession) fresh.getRequest().getSession(false))).andExpect(status().isOk());
    }

    @Test
    void everyOtherSessionOfTheSameCustomerEndsWhilstTheCurrentOneContinues() throws Exception {
        String email = uniqueEmail();
        addCustomer(email, true);
        MockHttpSession changing = loggedIn(email);
        MockHttpSession other = loggedIn(email);
        mockMvc.perform(get(ME).session(other)).andExpect(status().isOk());

        assertThat(change(changing, body(TEMP, NEW, NEW)).getResponse().getStatus()).isEqualTo(200);

        mockMvc.perform(get(ME).session(other))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        mockMvc.perform(get(ME).session(changing)).andExpect(status().isOk());
    }

    @Test
    void sessionsOfOtherCustomersAreNotAffected() throws Exception {
        String emailA = uniqueEmail();
        String emailB = uniqueEmail();
        addCustomer(emailA, true);
        addCustomer(emailB, false);
        MockHttpSession a = loggedIn(emailA);
        MockHttpSession b = loggedIn(emailB);

        assertThat(change(a, body(TEMP, NEW, NEW)).getResponse().getStatus()).isEqualTo(200);

        mockMvc.perform(get(ME).session(b)).andExpect(status().isOk());
        mockMvc.perform(get(PING).session(b)).andExpect(status().isOk());
    }

    @Test
    void customersWhoAreAlreadyActivatedMayStillChangeTheirPasswordAndKeepNormalRules() throws Exception {
        String email = uniqueEmail();
        addCustomer(email, false);
        MockHttpSession session = loggedIn(email);
        mockMvc.perform(get(PING).session(session)).andExpect(status().isOk());

        assertThat(change(session, body(TEMP, NEW, NEW)).getResponse().getStatus()).isEqualTo(200);

        mockMvc.perform(get(PING).session(session)).andExpect(status().isOk());
        mockMvc.perform(post(ADMIN_CUSTOMERS).with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isForbidden());
    }

    // ---- validation and error handling ----

    @Test
    void invalidRequestsAreRejectedWithProblemDetailsAndChangeNothing() throws Exception {
        String email = uniqueEmail();
        addCustomer(email, true);
        MockHttpSession session = loggedIn(email);
        String[][] cases = {
                {body(TEMP, NEW, NEW + "x"), "confirmPassword"},
                {body(TEMP, "Short-1", "Short-1"), "newPassword"},
                {body(TEMP, "a".repeat(129), "a".repeat(129)), "newPassword"},
                {body(TEMP, "", ""), "newPassword"},
                {body(TEMP, "            ", "            "), "newPassword"},
                {body(TEMP, "password1234", "password1234"), "newPassword"},
                {body(TEMP, TEMP, TEMP), "newPassword"},
                {body("Wrong-Current-123", NEW, NEW), "currentPassword"},
                {"{\"newPassword\":\"" + NEW + "\",\"confirmPassword\":\"" + NEW + "\"}", "currentPassword"},
        };

        for (String[] testCase : cases) {
            MvcResult result = mockMvc.perform(post(CHANGE).with(csrf()).session(session)
                            .contentType(MediaType.APPLICATION_JSON).content(testCase[0]))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.title").value("Validation Failed"))
                    .andExpect(jsonPath("$.errors[?(@.field == '" + testCase[1] + "')]").exists())
                    .andReturn();
            assertThat(result.getResponse().getContentAsString())
                    .doesNotContain(TEMP).doesNotContain(NEW).doesNotContain("{bcrypt}");
        }
        verify(directory, never()).changePassword(any(), any(), any(), any());
        mockMvc.perform(get(PING).session(session)).andExpect(status().isForbidden());
    }

    @Test
    void malformedJsonIsRejected() throws Exception {
        String email = uniqueEmail();
        addCustomer(email, true);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(post(CHANGE).with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON).content("{ nope"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void repeatedWrongCurrentPasswordsAreThrottled() throws Exception {
        String email = uniqueEmail();
        addCustomer(email, true);
        MockHttpSession session = loggedIn(email);
        for (int i = 0; i < 5; i++) {
            assertThat(change(session, body("Wrong-Current-123", NEW, NEW)).getResponse().getStatus()).isEqualTo(400);
        }

        mockMvc.perform(post(CHANGE).with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                        .content(body(TEMP, NEW, NEW)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    // ---- authentication, CSRF and identity ----

    @Test
    void unauthenticatedAndExpiredSessionRequestsAreRejected() throws Exception {
        mockMvc.perform(post(CHANGE).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body(TEMP, NEW, NEW)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        String email = uniqueEmail();
        addCustomer(email, true);
        MockHttpSession session = loggedIn(email);
        session.invalidate();
        mockMvc.perform(post(CHANGE).with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                        .content(body(TEMP, NEW, NEW)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void csrfProtectionRemainsEnabledForPasswordChange() throws Exception {
        String email = uniqueEmail();
        addCustomer(email, true);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(post(CHANGE).session(session).contentType(MediaType.APPLICATION_JSON).content(body(TEMP, NEW, NEW)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Invalid or missing CSRF token."));
        mockMvc.perform(post(CHANGE).with(csrf().useInvalidToken()).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(body(TEMP, NEW, NEW)))
                .andExpect(status().isForbidden());
        verify(directory, never()).changePassword(any(), any(), any(), any());
    }

    @Test
    void theCallerIsAlwaysTheSessionOwnerAndNeverAnIdentitySuppliedInTheRequest() throws Exception {
        String emailA = uniqueEmail();
        String emailB = uniqueEmail();
        UserAccountSnapshot a = addCustomer(emailA, true);
        UserAccountSnapshot b = addCustomer(emailB, true);
        String bHash = b.passwordHash();
        MockHttpSession sessionA = loggedIn(emailA);

        String json = "{\"userId\":\"" + b.userId() + "\",\"customerId\":\"" + b.tenantId() + "\",\"email\":\"" + emailB
                + "\",\"currentPassword\":\"" + TEMP + "\",\"newPassword\":\"" + NEW + "\",\"confirmPassword\":\"" + NEW + "\"}";
        mockMvc.perform(post(CHANGE).with(csrf()).session(sessionA).param("userId", b.userId().toString())
                        .header("X-User-Id", b.userId().toString()).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(a.userId().toString()));

        verify(directory, never()).changePassword(eq(b.userId()), any(), any(), any());
        assertThat(accounts.get(b.userId()).passwordHash()).isEqualTo(bHash);
        assertThat(accounts.get(b.userId()).mustChangePassword()).isTrue();
        assertThat(passwordEncoder.matches(NEW, accounts.get(a.userId()).passwordHash())).isTrue();
    }

    @Test
    void aCustomerCannotChangeAnotherCustomersPasswordEvenWithTheirCurrentPassword() throws Exception {
        String emailA = uniqueEmail();
        String emailB = uniqueEmail();
        addCustomer(emailA, false);
        UserAccountSnapshot b = addCustomer(emailB, false);
        MockHttpSession sessionA = loggedIn(emailA);
        String bHash = b.passwordHash();

        // A knows B's password (both use TEMP here) but the request still only ever acts on A.
        change(sessionA, body(TEMP, NEW, NEW));

        assertThat(accounts.get(b.userId()).passwordHash()).isEqualTo(bHash);
        assertThat(login(emailB, TEMP).getResponse().getStatus()).isEqualTo(200);
    }

    // ---- existing authorisation is not weakened ----

    @Test
    void restrictedSessionsStillCannotReachOrdinaryEndpointsOrAdminEndpoints() throws Exception {
        String email = uniqueEmail();
        addCustomer(email, true);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(get(PING).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post(ADMIN_CUSTOMERS).with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isForbidden());
        mockMvc.perform(post(ApiPaths.V1 + "/customers").with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isForbidden());
        mockMvc.perform(get(PING)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(ADMIN_CUSTOMERS).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void passwordChangeIsOnlyAvailableThroughPost() throws Exception {
        String email = uniqueEmail();
        addCustomer(email, false);
        MockHttpSession session = loggedIn(email);

        mockMvc.perform(get(CHANGE).session(session)).andExpect(status().is4xxClientError());
    }
}
