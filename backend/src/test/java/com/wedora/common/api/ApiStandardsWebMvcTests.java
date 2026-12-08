package com.wedora.common.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wedora.common.exception.ResourceNotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reference tests for Wedora's REST conventions: success envelope, RFC 9457 errors, validation, CORS.
 * Copy this style for real controllers. The controller below exists only in test sources and is
 * not part of the application (a nested @TestConfiguration is never picked up by component scanning).
 */
@WebMvcTest(controllers = ApiStandardsWebMvcTests.TestResourceController.class,
        excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class,
        UserDetailsServiceAutoConfiguration.class})
@ActiveProfiles("test")
class ApiStandardsWebMvcTests {

    private static final String BASE = ApiPaths.V1 + "/test-resources";
    private static final String PROBLEM_JSON = "application/problem+json";

    @TestConfiguration
    @RestController
    @RequestMapping(BASE)
    static class TestResourceController {

        public record CreateRequest(
                @NotBlank(message = "Name is required.") @Size(max = 100, message = "Name must be at most 100 characters.") String name,
                @NotBlank(message = "Email is required.") @Email(message = "Email must be valid.") @Size(max = 254) String email) {
        }

        @GetMapping("/{id}")
        public ApiResponse<Map<String, String>> getOne(@PathVariable String id) {
            return ApiResponse.of(Map.of("id", id));
        }

        @PostMapping
        public ResponseEntity<ApiResponse<Map<String, String>>> create(@Valid @RequestBody CreateRequest request) {
            return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.of(Map.of("name", request.name())));
        }

        @GetMapping("/search")
        public ApiResponse<String> search(@RequestParam @Size(min = 2, message = "Query must have at least 2 characters.") String q) {
            return ApiResponse.of(q);
        }

        @GetMapping("/by-number/{number}")
        public ApiResponse<Integer> byNumber(@PathVariable int number) {
            return ApiResponse.of(number);
        }

        @GetMapping("/missing")
        public ApiResponse<String> missing() {
            throw new ResourceNotFoundException("Test resource was not found.");
        }

        @GetMapping("/boom")
        public ApiResponse<String> boom() {
            throw new IllegalStateException("secret: select * from users where password = 'hunter2'");
        }
    }

    @Autowired
    private MockMvc mockMvc;

    // ---- success ----

    @Test
    void successResponsesUseDataAndMetaEnvelope() throws Exception {
        mockMvc.perform(get(BASE + "/abc"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.data.id").value("abc"))
                .andExpect(jsonPath("$.meta.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.meta.page").doesNotExist());
    }

    @Test
    void createReturns201WithEnvelope() throws Exception {
        mockMvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Asha\",\"email\":\"asha@example.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("Asha"));
    }

    // ---- errors are RFC 9457 problem details ----

    @Test
    void notFoundIsAProblemDetail() throws Exception {
        mockMvc.perform(get(BASE + "/missing"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Resource Not Found"))
                .andExpect(jsonPath("$.detail").value("Test resource was not found."))
                .andExpect(jsonPath("$.instance").value(BASE + "/missing"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    void validationErrorsListEveryInvalidField() throws Exception {
        mockMvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"email\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.detail").value("One or more request fields are invalid."))
                .andExpect(jsonPath("$.errors.length()").value(2))
                .andExpect(jsonPath("$.errors[?(@.field == 'email')].message").value("Email must be valid."))
                .andExpect(jsonPath("$.errors[?(@.field == 'name')].message").value("Name is required."));
    }

    @Test
    void malformedJsonReturns400WithoutParserDetails() throws Exception {
        mockMvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{ not json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Malformed Request"))
                .andExpect(jsonPath("$.detail").value("Request body is missing or malformed."))
                .andExpect(content().string(not(containsString("JsonParseException"))));
    }

    @Test
    void missingRequiredParameterReturns400() throws Exception {
        mockMvc.perform(get(BASE + "/search"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void invalidParameterValueReturnsValidationErrors() throws Exception {
        mockMvc.perform(get(BASE + "/search").param("q", "a"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors[0].field").value("q"))
                .andExpect(jsonPath("$.errors[0].message").value("Query must have at least 2 characters."));
    }

    @Test
    void parameterTypeMismatchReturns400() throws Exception {
        mockMvc.perform(get(BASE + "/by-number/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON));
    }

    @Test
    void unsupportedHttpMethodReturns405() throws Exception {
        mockMvc.perform(delete(BASE + "/abc"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists("Allow"))
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(405));
    }

    @Test
    void unsupportedMediaTypeReturns415() throws Exception {
        mockMvc.perform(post(BASE).contentType(MediaType.TEXT_PLAIN).content("hello"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON));
    }

    @Test
    void unknownEndpointReturns404ProblemDetail() throws Exception {
        mockMvc.perform(get(ApiPaths.V1 + "/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("The requested resource was not found."))
                .andExpect(jsonPath("$.instance").value(ApiPaths.V1 + "/does-not-exist"));
    }

    @Test
    void unexpectedExceptionsReturnAGenericProblemWithAnErrorId() throws Exception {
        mockMvc.perform(get(BASE + "/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred. Please try again later."))
                .andExpect(jsonPath("$.errorId").isNotEmpty())
                .andExpect(content().string(not(containsString("hunter2"))))
                .andExpect(content().string(not(containsString("select"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))));
    }

    // ---- CORS ----

    @Test
    void developmentOriginsAreAllowed() throws Exception {
        for (String origin : new String[] {"http://localhost:5173", "http://localhost:5174"}) {
            mockMvc.perform(get(BASE + "/abc").header("Origin", origin))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Allow-Origin", origin))
                    .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        }
    }

    @Test
    void unapprovedOriginsAreRejected() throws Exception {
        mockMvc.perform(get(BASE + "/abc").header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void preflightIsAnsweredForAllowedOrigin() throws Exception {
        mockMvc.perform(options(BASE)
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Methods", containsString("POST")));
    }

    @Test
    void preflightIsRejectedForUnapprovedOrigin() throws Exception {
        mockMvc.perform(options(BASE)
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
    }

    @Test
    void preflightIsRejectedForUnapprovedHeader() throws Exception {
        mockMvc.perform(options(BASE)
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "x-custom-header"))
                .andExpect(status().isForbidden());
    }
}
