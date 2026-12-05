package com.example.tickets.account;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Login JWT configuration (issue #113): {@code account.jwt.secret} (from the ACCOUNT_JWT_SECRET
 * environment variable, never committed) and {@code account.jwt.ttl}, which defaults to one hour.
 * The {@code @NotBlank} check runs during binding, so an unset or blank secret fails the startup
 * rather than silently issuing unsigned-quality tokens.
 */
@Validated
@ConfigurationProperties(prefix = "account.jwt")
public record JwtProperties(@NotBlank String secret, Duration ttl) {

    public JwtProperties {
        if (ttl == null) {
            ttl = Duration.ofHours(1);
        }
    }
}
