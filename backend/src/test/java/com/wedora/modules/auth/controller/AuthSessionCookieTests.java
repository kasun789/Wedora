package com.wedora.modules.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.entity.TenantStatus;
import com.wedora.modules.customer.entity.UserRole;
import com.wedora.modules.customer.service.CustomerAccountService;
import com.wedora.modules.customer.service.UserAccountDirectory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Runs against a real embedded server, because cookie attributes and session-id changes are produced by the servlet
 * container and cannot be observed with MockMvc. Cookies are handled by hand so every attribute can be checked.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AuthSessionCookieTests {

    private static final String PASSWORD = "Correct-Horse-9!";
    private static final String SESSION = "WEDORA_SESSION";
    private static final String CSRF = "XSRF-TOKEN";

    @LocalServerPort
    private int port;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private UserAccountDirectory directory;

    @MockitoBean
    private CustomerAccountService customerAccountService;

    private final HttpClient client = HttpClient.newHttpClient();

    private String givenCustomer() {
        String email = "customer-" + UUID.randomUUID() + "@example.com";
        when(directory.findByEmail(email)).thenReturn(Optional.of(new UserAccountSnapshot(UUID.randomUUID(),
                UUID.randomUUID(), email, "Sample Customer", passwordEncoder.encode(PASSWORD), UserRole.CUSTOMER, true,
                TenantStatus.ACTIVE, false)));
        return email;
    }

    private HttpResponse<String> send(String method, String path, Map<String, String> cookies, String csrfToken,
                                      String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (!cookies.isEmpty()) {
            StringBuilder header = new StringBuilder();
            cookies.forEach((name, value) -> header.append(header.length() == 0 ? "" : "; ").append(name).append('=').append(value));
            request.header("Cookie", header.toString());
        }
        if (csrfToken != null) {
            request.header("X-XSRF-TOKEN", csrfToken);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Last Set-Cookie header for the cookie, or null. */
    private static String setCookie(HttpResponse<?> response, String name) {
        List<String> all = response.headers().allValues("Set-Cookie");
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).startsWith(name + "=")) {
                return all.get(i);
            }
        }
        return null;
    }

    private static String cookieValue(String setCookie) {
        String pair = setCookie.substring(0, setCookie.indexOf(';') < 0 ? setCookie.length() : setCookie.indexOf(';'));
        return pair.substring(pair.indexOf('=') + 1);
    }

    private record Csrf(Map<String, String> cookies, String token) {
    }

    /** Fetches a CSRF token, sending the given cookies (the CSRF cookie is kept if one is already present). */
    private Csrf csrf(Map<String, String> cookies) throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/auth/csrf", cookies, null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        Map<String, String> updated = new LinkedHashMap<>(cookies);
        String issued = setCookie(response, CSRF);
        if (issued != null) {
            updated.put(CSRF, cookieValue(issued));
        }
        return new Csrf(updated, JsonPath.read(response.body(), "$.data.token"));
    }

    private HttpResponse<String> login(Map<String, String> cookies, Csrf csrf, String email) throws Exception {
        return send("POST", "/api/v1/auth/login", csrf.cookies().isEmpty() ? cookies : csrf.cookies(), csrf.token(),
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
    }

    @Test
    void sessionCookieIsHttpOnlySameSiteAndScopedToTheWholeSite() throws Exception {
        String email = givenCustomer();
        Csrf csrf = csrf(Map.of());

        HttpResponse<String> response = login(Map.of(), csrf, email);

        assertThat(response.statusCode()).isEqualTo(200);
        String sessionCookie = setCookie(response, SESSION);
        assertThat(sessionCookie).isNotNull();
        assertThat(sessionCookie.toLowerCase()).contains("httponly").contains("samesite=lax").contains("path=/");
        // Plain http on localhost in the test profile; production sets Secure (checked in ProductionProfileTests).
        assertThat(sessionCookie.toLowerCase()).doesNotContain("secure");
    }

    @Test
    void csrfCookieIsHttpOnlyAndRotatedAtLogin() throws Exception {
        String email = givenCustomer();
        Csrf before = csrf(Map.of());
        String initial = before.cookies().get(CSRF);

        HttpResponse<String> response = login(Map.of(), before, email);

        String rotated = setCookie(response, CSRF);
        assertThat(rotated).isNotNull();
        assertThat(rotated.toLowerCase()).contains("httponly").contains("samesite=lax");
        assertThat(cookieValue(rotated)).isNotEqualTo(initial);
    }

    @Test
    void anonymousRequestsDoNotCreateSessions() throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/auth/me", Map.of(), null, null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(setCookie(response, SESSION)).isNull();
    }

    @Test
    void loggingInAgainChangesTheSessionIdAndTheOldIdStopsWorking() throws Exception {
        String email = givenCustomer();
        Csrf first = csrf(Map.of());
        HttpResponse<String> firstLogin = login(Map.of(), first, email);
        String sessionA = cookieValue(setCookie(firstLogin, SESSION));
        Map<String, String> cookiesAfterFirst = new LinkedHashMap<>();
        cookiesAfterFirst.put(SESSION, sessionA);
        cookiesAfterFirst.put(CSRF, cookieValue(setCookie(firstLogin, CSRF)));
        assertThat(send("GET", "/api/v1/auth/me", cookiesAfterFirst, null, null).statusCode()).isEqualTo(200);

        Csrf second = csrf(cookiesAfterFirst);
        HttpResponse<String> secondLogin = send("POST", "/api/v1/auth/login", second.cookies(), second.token(),
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");

        assertThat(secondLogin.statusCode()).isEqualTo(200);
        String sessionB = cookieValue(setCookie(secondLogin, SESSION));
        assertThat(sessionB).isNotEqualTo(sessionA);
        assertThat(send("GET", "/api/v1/auth/me", Map.of(SESSION, sessionA), null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/v1/auth/me", Map.of(SESSION, sessionB), null, null).statusCode()).isEqualTo(200);
    }

    @Test
    void logoutExpiresTheCookieAndTheOldSessionCannotBeReused() throws Exception {
        String email = givenCustomer();
        Csrf csrf = csrf(Map.of());
        HttpResponse<String> loginResponse = login(Map.of(), csrf, email);
        String session = cookieValue(setCookie(loginResponse, SESSION));
        Map<String, String> cookies = new LinkedHashMap<>();
        cookies.put(SESSION, session);
        cookies.put(CSRF, cookieValue(setCookie(loginResponse, CSRF)));
        Csrf afterLogin = csrf(cookies);

        HttpResponse<String> logout = send("POST", "/api/v1/auth/logout", afterLogin.cookies(), afterLogin.token(), null);

        assertThat(logout.statusCode()).isEqualTo(204);
        String expired = setCookie(logout, SESSION);
        assertThat(expired).isNotNull();
        assertThat(expired.toLowerCase()).contains("max-age=0");
        assertThat(send("GET", "/api/v1/auth/me", Map.of(SESSION, session), null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void stateChangingRequestsWithoutTheCsrfHeaderAreRejected() throws Exception {
        String email = givenCustomer();
        Csrf csrf = csrf(Map.of());

        HttpResponse<String> response = send("POST", "/api/v1/auth/login", csrf.cookies(), null,
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(setCookie(response, SESSION)).isNull();
    }
}
