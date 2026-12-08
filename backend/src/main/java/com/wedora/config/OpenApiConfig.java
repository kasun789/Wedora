package com.wedora.config;

import com.wedora.common.api.ApiPaths;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.DateTimeSchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Central OpenAPI definition. Whether the documentation is served at all is decided per profile
 * ({@code springdoc.api-docs.enabled}, {@code springdoc.swagger-ui.enabled}); it is off by default and in prod.
 *
 * <p>Business endpoints may reference the shared error responses, e.g.
 * {@code @ApiResponse(responseCode = "400", ref = "#/components/responses/BadRequest")}.
 * Every operation under {@link ApiPaths#BASE} automatically documents the generic 500 response.
 */
@Configuration
public class OpenApiConfig {

    private static final String PROBLEM_MEDIA_TYPE = "application/problem+json";
    private static final String PROBLEM_SCHEMA_REF = "#/components/schemas/ProblemDetail";
    private static final String OPERATIONS_TAG = "Operations";

    @Bean
    public OpenAPI wedoraOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Wedora API")
                        .version("1.0")
                        .description("REST API of the Wedora digital wedding invitation platform. "
                                + "Business endpoints live under " + ApiPaths.V1 + ". "
                                + "Errors use RFC 9457 problem details (application/problem+json)."))
                .paths(operationalPaths())
                .components(new Components()
                        .addSchemas("ProblemDetail", problemDetailSchema())
                        .addSecuritySchemes("sessionCookie", new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY).in(SecurityScheme.In.COOKIE).name("WEDORA_SESSION")
                                .description("HttpOnly session cookie set by POST /api/v1/auth/login. State-changing requests "
                                        + "must also send the X-XSRF-TOKEN header (see GET /api/v1/auth/csrf)."))
                        .addResponses("BadRequest", problemResponse("The request is malformed or failed validation."))
                        .addResponses("Unauthorized", problemResponse("Authentication is required."))
                        .addResponses("Forbidden", problemResponse("The caller is not allowed to perform this operation."))
                        .addResponses("Conflict", problemResponse("The request conflicts with existing data, e.g. a duplicate value."))
                        .addResponses("TooManyRequests", problemResponse("Too many failed attempts. See the Retry-After header."))
                        .addResponses("NotFound", problemResponse("The requested resource does not exist."))
                        .addResponses("MethodNotAllowed", problemResponse("The HTTP method is not supported for this resource."))
                        .addResponses("UnsupportedMediaType", problemResponse("The request content type is not supported."))
                        .addResponses("InternalServerError",
                                problemResponse("Unexpected server error. The errorId matches an entry in the server log.")));
    }

    /** Adds the generic 500 response to every versioned API operation that does not declare one. */
    @Bean
    public OpenApiCustomizer standardErrorResponsesCustomizer() {
        return openApi -> {
            if (openApi.getPaths() == null) {
                return;
            }
            openApi.getPaths().forEach((path, item) -> {
                if (!path.startsWith(ApiPaths.BASE + "/")) {
                    return;
                }
                item.readOperations().forEach(operation -> {
                    if (operation.getResponses() == null) {
                        operation.setResponses(new ApiResponses());
                    }
                    operation.getResponses().putIfAbsent("500",
                            new ApiResponse().$ref("#/components/responses/InternalServerError"));
                });
            });
        };
    }

    private static Paths operationalPaths() {
        return new Paths()
                .addPathItem(ApiPaths.V1 + "/auth/logout", logoutPath())
                .addPathItem("/actuator/health", healthPath("Overall application health",
                        "Aggregated health, including the database connection. Returns only the status, never details."))
                .addPathItem("/actuator/health/liveness", healthPath("Liveness probe",
                        "UP while the application process is running correctly. Does not check the database."))
                .addPathItem("/actuator/health/readiness", healthPath("Readiness probe",
                        "UP when the application can serve traffic, which includes a working database connection."));
    }

    /** Logout is handled by Spring Security's logout filter, so it is described here rather than on a controller. */
    private static PathItem logoutPath() {
        return new PathItem().post(new Operation()
                .addTagsItem("Authentication")
                .summary("Log out")
                .description("Invalidates the session and expires the session cookie. Idempotent: succeeds even when "
                        + "there is no valid session. Requires the CSRF header.")
                .responses(new ApiResponses()
                        .addApiResponse("204", new ApiResponse().description("Logged out"))
                        .addApiResponse("403", new ApiResponse().$ref("#/components/responses/Forbidden"))));
    }

    private static PathItem healthPath(String summary, String description) {
        Schema<?> health = new ObjectSchema().addProperty("status",
                new StringSchema()._enum(List.of("UP", "DOWN", "OUT_OF_SERVICE", "UNKNOWN")));
        Content content = new Content().addMediaType("application/json", new MediaType().schema(health));
        return new PathItem().get(new Operation()
                .addTagsItem(OPERATIONS_TAG)
                .summary(summary)
                .description(description)
                .responses(new ApiResponses()
                        .addApiResponse("200", new ApiResponse().description("Healthy").content(content))
                        .addApiResponse("503", new ApiResponse().description("Not healthy").content(content))));
    }

    private static ApiResponse problemResponse(String description) {
        return new ApiResponse()
                .description(description)
                .content(new Content().addMediaType(PROBLEM_MEDIA_TYPE,
                        new MediaType().schema(new Schema<>().$ref(PROBLEM_SCHEMA_REF))));
    }

    private static Schema<?> problemDetailSchema() {
        Schema<?> fieldError = new ObjectSchema()
                .addProperty("field", new StringSchema().example("email"))
                .addProperty("message", new StringSchema().example("Email must be valid."));
        return new ObjectSchema()
                .description("RFC 9457 problem details with Wedora extensions (timestamp, errors, errorId).")
                .addProperty("type", new StringSchema().example("about:blank"))
                .addProperty("title", new StringSchema().example("Validation Failed"))
                .addProperty("status", new IntegerSchema().example(400))
                .addProperty("detail", new StringSchema().example("One or more request fields are invalid."))
                .addProperty("instance", new StringSchema().example("/api/v1/example"))
                .addProperty("timestamp", new DateTimeSchema())
                .addProperty("errors", new ArraySchema().items(fieldError)
                        .description("Present on validation failures only."))
                .addProperty("errorId", new StringSchema()
                        .description("Present on 5xx responses only; quote it when reporting a problem."));
    }
}
