package com.wedora.config;

import com.wedora.common.api.ApiPaths;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * CORS for the REST API (all versions under {@link ApiPaths#BASE}) at the MVC level, using {@link CorsPolicy}.
 * In the running application the Spring Security CORS filter answers first, with the same policy.
 * Actuator has its own CORS support, configured in application.yml from the same origins property.
 */
@Configuration
@EnableConfigurationProperties(CorsProperties.class)
public class WebConfig implements WebMvcConfigurer {

    private final CorsProperties corsProperties;

    public WebConfig(CorsProperties corsProperties) {
        this.corsProperties = corsProperties;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping(ApiPaths.BASE + "/**")
                .allowedOrigins(corsProperties.allowedOrigins().toArray(String[]::new))
                .allowedMethods(CorsPolicy.METHODS.toArray(String[]::new))
                .allowedHeaders(CorsPolicy.HEADERS.toArray(String[]::new))
                .exposedHeaders(CorsPolicy.EXPOSED_HEADERS.toArray(String[]::new))
                .allowCredentials(true)
                .maxAge(CorsPolicy.MAX_AGE_SECONDS);
    }
}
