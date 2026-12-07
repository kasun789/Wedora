package com.wedora.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class CorsPropertiesTests {

    @Test
    void acceptsExplicitOrigins() {
        CorsProperties properties = new CorsProperties(List.of("https://app.example.com"));

        assertThat(properties.allowedOrigins()).containsExactly("https://app.example.com");
    }

    @Test
    void rejectsMissingOrEmptyOrigins() {
        assertThatThrownBy(() -> new CorsProperties(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CorsProperties(List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsWildcardsAndBlankOrigins() {
        assertThatThrownBy(() -> new CorsProperties(List.of("*"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CorsProperties(List.of("https://*.example.com"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CorsProperties(List.of(" "))).isInstanceOf(IllegalArgumentException.class);
    }
}
