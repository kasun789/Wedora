package com.wedora.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Frontend origins allowed to call the backend ({@code wedora.cors.allowed-origins}).
 * Used for both the REST API and Actuator CORS so the two cannot drift apart.
 * Startup fails if the list is missing, empty or contains a wildcard.
 */
@ConfigurationProperties(prefix = "wedora.cors")
public record CorsProperties(List<String> allowedOrigins) {

    public CorsProperties {
        if (allowedOrigins == null || allowedOrigins.isEmpty()) {
            throw new IllegalArgumentException(
                    "wedora.cors.allowed-origins must list at least one origin (set CORS_ALLOWED_ORIGINS in production)");
        }
        if (allowedOrigins.stream().anyMatch(origin -> origin == null || origin.isBlank() || origin.contains("*"))) {
            throw new IllegalArgumentException(
                    "wedora.cors.allowed-origins must contain explicit origins; blank values and wildcards are not allowed");
        }
        allowedOrigins = List.copyOf(allowedOrigins);
    }
}
