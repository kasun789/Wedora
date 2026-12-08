package com.wedora.config;

import java.util.List;
import org.springframework.web.cors.CorsConfiguration;

/**
 * The one definition of the API's CORS policy, used by both the MVC CORS mapping ({@link WebConfig}) and the
 * Spring Security CORS filter ({@link SecurityConfig}) so they cannot drift apart.
 *
 * <p>Credentials are allowed because authentication uses a session cookie. That is only safe because origins are
 * always explicit ({@link CorsProperties} rejects wildcards).
 */
final class CorsPolicy {

    static final List<String> METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    static final List<String> HEADERS = List.of("Content-Type", "Accept", "X-XSRF-TOKEN");
    static final List<String> EXPOSED_HEADERS = List.of("Retry-After");
    static final long MAX_AGE_SECONDS = 3600;

    private CorsPolicy() {
    }

    static CorsConfiguration forApi(CorsProperties properties) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(properties.allowedOrigins());
        configuration.setAllowedMethods(METHODS);
        configuration.setAllowedHeaders(HEADERS);
        configuration.setExposedHeaders(EXPOSED_HEADERS);
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(MAX_AGE_SECONDS);
        return configuration;
    }
}
