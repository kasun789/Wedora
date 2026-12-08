package com.wedora.config;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.wedora.modules.customer.service.CustomerAccountService;
import com.wedora.modules.customer.service.UserAccountDirectory;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Health endpoints, Actuator exposure and CORS, and OpenAPI documentation (test profile, no database). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ActuatorAndOpenApiTests {

    /** No database in this test profile, so the repository-backed service is replaced by a mock. */
    @MockitoBean
    private CustomerAccountService customerAccountService;

    @MockitoBean
    private UserAccountDirectory userAccountDirectory;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthLivenessAndReadinessEndpointsReportUp() throws Exception {
        for (String path : new String[] {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"}) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));
        }
    }

    @Test
    void healthDoesNotExposeDetails() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist());
    }

    @Test
    void otherActuatorEndpointsAreNotExposed() throws Exception {
        for (String path : new String[] {"/actuator/env", "/actuator/beans", "/actuator/configprops", "/actuator/mappings", "/actuator/info"}) {
            mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void actuatorAllowsDevelopmentOrigins() throws Exception {
        mockMvc.perform(get("/actuator/health").header("Origin", "http://localhost:5173"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }

    @Test
    void actuatorRejectsUnapprovedOrigins() throws Exception {
        mockMvc.perform(get("/actuator/health").header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden());
    }

    @Test
    void openApiDocumentDescribesWedoraApi() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Wedora API"))
                .andExpect(jsonPath("$.info.version").value("1.0"))
                .andExpect(jsonPath("$.info.description").isNotEmpty())
                .andExpect(jsonPath("$.components.schemas.ProblemDetail").exists())
                .andExpect(jsonPath("$.components.responses.BadRequest").exists())
                .andExpect(jsonPath("$.paths['/actuator/health']").exists())
                .andExpect(jsonPath("$.paths['/actuator/health/readiness']").exists());
    }

    @Test
    void swaggerUiIsAvailableWhenEnabled() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }
}
