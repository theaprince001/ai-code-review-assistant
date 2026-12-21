package com.prince.codereview.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityConfigTest {

    private final SecurityConfig config = new SecurityConfig();

    @Test
    void jwtSigningKeyMustBePresentAndDecodeToExactly32Bytes() {
        assertThatThrownBy(() -> config.jwtDecoder(""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("JWT_SIGNING_SECRET must be configured");
        assertThatThrownBy(() -> config.jwtEncoder(Base64.getEncoder().encodeToString(new byte[16])))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exactly 32 bytes");
        assertThat(config.jwtDecoder(Base64.getEncoder().encodeToString(new byte[32]))).isNotNull();
    }

    @Test
    void corsAllowsOnlyConfiguredExactOriginsWithoutCookies() {
        var source = config.corsConfigurationSource("https://dashboard.example.test");
        var request = new MockHttpServletRequest("GET", "/api/reviews");
        var cors = source.getCorsConfiguration(request);

        assertThat(cors.getAllowedOrigins()).containsExactly("https://dashboard.example.test");
        assertThat(cors.getAllowCredentials()).isFalse();
        assertThatThrownBy(() -> config.corsConfigurationSource("*"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exact frontend origins");
    }
}
