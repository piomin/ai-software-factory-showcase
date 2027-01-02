package com.example.tickets.account;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the JWT signing configuration (issue #113) and the login-time organizer list
 * {@link AuthProperties} (issue #218). Creating {@link JwtService} eagerly derives the key, so a
 * missing secret fails startup.
 */
@Configuration
@EnableConfigurationProperties({JwtProperties.class, AuthProperties.class})
class JwtConfiguration {

    @Bean
    JwtService jwtService(JwtProperties jwtProperties) {
        return new JwtService(jwtProperties);
    }
}
