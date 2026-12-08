package com.wedora.config;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.wedora.modules.customer.service.CustomerAccountService;
import com.wedora.modules.customer.service.UserAccountDirectory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Verifies the real application-prod.yml. The "test" profile is listed first only to switch the database off;
 * "prod" is listed last so its values win. CORS_ALLOWED_ORIGINS stands in for the production environment variable.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "prod"})
@TestPropertySource(properties = "CORS_ALLOWED_ORIGINS=https://app.wedora.example")
class ProductionProfileTests {

    /** No database in this test profile, so the repository-backed service is replaced by a mock. */
    @MockitoBean
    private CustomerAccountService customerAccountService;

    @MockitoBean
    private UserAccountDirectory userAccountDirectory;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Environment env;

    @Test
    void apiDocumentationIsDisabled() throws Exception {
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
    }

    @Test
    void corsOriginsComeFromTheEnvironmentOnly() throws Exception {
        assertThat(env.getProperty("wedora.cors.allowed-origins")).isEqualTo("https://app.wedora.example");

        mockMvc.perform(get("/actuator/health").header("Origin", "https://app.wedora.example"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://app.wedora.example"));
        mockMvc.perform(get("/actuator/health").header("Origin", "http://localhost:5173"))
                .andExpect(status().isForbidden());
    }

    @Test
    void sessionCookieIsSecureHttpOnlyAndSameSite() {
        assertThat(env.getProperty("server.servlet.session.cookie.secure", Boolean.class)).isTrue();
        assertThat(env.getProperty("server.servlet.session.cookie.http-only", Boolean.class)).isTrue();
        assertThat(env.getProperty("server.servlet.session.cookie.same-site")).isEqualTo("lax");
    }

    @Test
    void containsNoDevelopmentOnlySettings() {
        assertThat(env.getProperty("spring.config.import")).isNull();
        assertThat(env.getProperty("logging.level.com.wedora")).isEqualTo("INFO");
        assertThat(env.getProperty("spring.jpa.show-sql", Boolean.class)).isFalse();
    }
}
