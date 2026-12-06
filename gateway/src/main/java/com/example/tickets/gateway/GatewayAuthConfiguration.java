package com.example.tickets.gateway;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;

/**
 * Wires gateway-side token verification (issue #118). {@code account.jwt.secret} is the shared
 * signing key injected through {@code ACCOUNT_JWT_SECRET} (config only here - the gateway never
 * reads another service's data, N3); deriving the key eagerly in {@link JwtAuthenticationFilter}
 * means a missing or too-short secret fails startup instead of accepting tokens at runtime.
 */
@Configuration
@EnableConfigurationProperties(GatewayAuthProperties.class)
class GatewayAuthConfiguration {

    @Bean
    JwtAuthenticationFilter jwtAuthenticationFilter(
            @Value("${account.jwt.secret:}") String secret,
            GatewayAuthProperties authProperties) {
        return new JwtAuthenticationFilter(secret, authProperties);
    }
}
