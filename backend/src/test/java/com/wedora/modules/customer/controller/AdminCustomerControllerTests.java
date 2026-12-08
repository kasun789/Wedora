package com.wedora.modules.customer.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wedora.common.api.ApiPaths;
import com.wedora.common.exception.ConflictException;
import com.wedora.common.exception.ForbiddenException;
import com.wedora.common.exception.UnauthorizedException;
import com.wedora.common.security.AdminAuthorizer;
import com.wedora.common.security.AdminIdentity;
import com.wedora.modules.customer.dto.CreateCustomerRequest;
import com.wedora.modules.customer.dto.CustomerCreationResponse;
import com.wedora.modules.customer.service.CustomerAccountService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Controller behaviour with a stand-in authorizer: header X-Test-Admin = administrator, X-Test-Customer = an
 * authenticated non-administrator, no header = unauthenticated. The stand-in exists only in test sources;
 * the real deny-by-default behaviour is covered by {@link AdminAccessDefaultDenyTests}.
 */
@WebMvcTest(controllers = AdminCustomerController.class,
        excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class,
        UserDetailsServiceAutoConfiguration.class})
@ActiveProfiles("test")
class AdminCustomerControllerTests {

    private static final String URL = ApiPaths.ADMIN + "/customers";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String VALID_BODY =
            "{\"fullName\":\"Sample Customer\",\"email\":\"customer@example.com\",\"phoneNumber\":\"+94771234567\"}";

    @TestConfiguration
    static class StandInAuthorizer {

        @Bean
        AdminAuthorizer adminAuthorizer() {
            return request -> {
                if (request.getHeader("X-Test-Customer") != null) {
                    throw new ForbiddenException("Administrator access is required.");
                }
                String adminId = request.getHeader("X-Test-Admin");
                if (adminId == null) {
                    throw new UnauthorizedException("Authentication is required.");
                }
                return new AdminIdentity(UUID.fromString(adminId));
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CustomerAccountService customerAccountService;

    private static String body(String fullName, String email, String phone) {
        return "{\"fullName\":" + fullName + ",\"email\":" + email + ",\"phoneNumber\":" + phone + "}";
    }

    @Test
    void createsCustomerAndReturnsCredentialsOnceWithNoCaching() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        when(customerAccountService.createCustomerAccount(any(), eq(adminId))).thenReturn(new CustomerCreationResponse(
                customerId, "Sample Customer", "customer@example.com", "+94771234567", "ACTIVE", true,
                "Temp-Passw0rd!", Instant.parse("2026-12-07T10:30:00Z")));

        mockMvc.perform(post(URL).header("X-Test-Admin", adminId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.customerId").value(customerId.toString()))
                .andExpect(jsonPath("$.data.fullName").value("Sample Customer"))
                .andExpect(jsonPath("$.data.email").value("customer@example.com"))
                .andExpect(jsonPath("$.data.accountStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.mustChangePassword").value(true))
                .andExpect(jsonPath("$.data.temporaryPassword").value("Temp-Passw0rd!"))
                .andExpect(jsonPath("$.data.createdAt").value("2026-12-07T10:30:00Z"))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.meta.timestamp").isNotEmpty());

        ArgumentCaptor<CreateCustomerRequest> captor = ArgumentCaptor.forClass(CreateCustomerRequest.class);
        verify(customerAccountService).createCustomerAccount(captor.capture(), eq(adminId));
        org.assertj.core.api.Assertions.assertThat(captor.getValue().email()).isEqualTo("customer@example.com");
    }

    @Test
    void rejectsMissingFullName() throws Exception {
        mockMvc.perform(post(URL).header("X-Test-Admin", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"customer@example.com\",\"phoneNumber\":\"+94771234567\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors[?(@.field == 'fullName')].message").value("Full name is required."));
        verifyNoInteractions(customerAccountService);
    }

    @Test
    void rejectsInvalidEmail() throws Exception {
        mockMvc.perform(post(URL).header("X-Test-Admin", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("\"Sample\"", "\"not-an-email\"", "\"+94771234567\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'email')].message").value("Email must be valid."));
        verifyNoInteractions(customerAccountService);
    }

    @Test
    void rejectsInvalidPhoneNumber() throws Exception {
        mockMvc.perform(post(URL).header("X-Test-Admin", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("\"Sample\"", "\"customer@example.com\"", "\"12345\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("phoneNumber"));
        verifyNoInteractions(customerAccountService);
    }

    @Test
    void rejectsMalformedJson() throws Exception {
        mockMvc.perform(post(URL).header("X-Test-Admin", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{ nope"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON));
    }

    @Test
    void ignoresClientSuppliedTenantIdentifiers() throws Exception {
        UUID adminId = UUID.randomUUID();
        when(customerAccountService.createCustomerAccount(any(), eq(adminId))).thenReturn(new CustomerCreationResponse(
                UUID.randomUUID(), "Sample Customer", "customer@example.com", "+94771234567", "ACTIVE", true,
                "x", Instant.now()));

        mockMvc.perform(post(URL).header("X-Test-Admin", adminId.toString()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Sample\",\"email\":\"customer@example.com\","
                                + "\"phoneNumber\":\"+94771234567\",\"tenantId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated());

        // The request type has no tenant field at all, so the supplied value cannot reach the service.
        org.assertj.core.api.Assertions.assertThat(CreateCustomerRequest.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .containsExactly("fullName", "email", "phoneNumber");
    }

    @Test
    void duplicateEmailReturns409ProblemDetail() throws Exception {
        when(customerAccountService.createCustomerAccount(any(), any()))
                .thenThrow(new ConflictException("A customer account with this email already exists."));

        mockMvc.perform(post(URL).header("X-Test-Admin", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Conflict"))
                .andExpect(jsonPath("$.detail").value("A customer account with this email already exists."))
                .andExpect(jsonPath("$.instance").value(URL))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    void unauthenticatedRequestIsRejectedBeforeAnythingElse() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
        verifyNoInteractions(customerAccountService);
    }

    @Test
    void unauthenticatedRequestWithInvalidBodyStillGets401NotValidationDetails() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errors").doesNotExist());
    }

    @Test
    void authenticatedNonAdministratorIsForbidden() throws Exception {
        mockMvc.perform(post(URL).header("X-Test-Customer", "true")
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));
        verifyNoInteractions(customerAccountService);
    }
}
