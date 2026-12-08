package com.wedora.modules.customer.controller;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wedora.common.api.ApiPaths;
import com.wedora.common.security.ProblemDetailAccessDeniedHandler;
import com.wedora.common.security.ProblemDetailAuthenticationEntryPoint;
import com.wedora.common.security.ProblemResponseWriter;
import com.wedora.config.PasswordConfig;
import com.wedora.config.SecurityConfig;
import com.wedora.modules.auth.security.CustomerUserDetailsService;
import com.wedora.modules.customer.service.CustomerAccountService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The production default: no AdminAuthorizer is registered, so every admin request is rejected, whatever
 * credentials or headers it carries. Authorization must not be weakened while authentication does not exist.
 */
@WebMvcTest(controllers = AdminCustomerController.class)
@Import({SecurityConfig.class, PasswordConfig.class, ProblemResponseWriter.class,
        ProblemDetailAuthenticationEntryPoint.class, ProblemDetailAccessDeniedHandler.class})
@ActiveProfiles("test")
class AdminAccessDefaultDenyTests {

    private static final String URL = ApiPaths.ADMIN + "/customers";
    private static final String VALID_BODY =
            "{\"fullName\":\"Sample Customer\",\"email\":\"customer@example.com\",\"phoneNumber\":\"+94771234567\"}";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CustomerAccountService customerAccountService;

    @MockitoBean
    private CustomerUserDetailsService customerUserDetailsService;

    @Test
    void createCustomerIsDeniedEvenWithCredentialLookingHeaders() throws Exception {
        mockMvc.perform(post(URL)
                        .header("Authorization", "Bearer anything")
                        .header("X-Test-Admin", "00000000-0000-0000-0000-000000000001")
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401));
        verifyNoInteractions(customerAccountService);
    }

    @Test
    void everyMethodAndUnknownAdminPathIsDenied() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(ApiPaths.ADMIN + "/does-not-exist")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(ApiPaths.ADMIN)).andExpect(status().isUnauthorized());
        verifyNoInteractions(customerAccountService);
    }

    @Test
    void corsPreflightIsNotBlockedByTheBoundary() throws Exception {
        mockMvc.perform(options(URL)
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type"))
                .andExpect(status().isOk());
    }

    @Test
    void thereIsNoPublicRegistrationEndpoint() throws Exception {
        for (String path : new String[] {ApiPaths.V1 + "/customers", ApiPaths.V1 + "/register", ApiPaths.V1 + "/auth/register"}) {
            // 404 or 405 depending on how Spring treats an unmapped POST; what matters is that it is rejected.
            mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                    .andExpect(status().is4xxClientError());
        }
        verifyNoInteractions(customerAccountService);
    }
}
