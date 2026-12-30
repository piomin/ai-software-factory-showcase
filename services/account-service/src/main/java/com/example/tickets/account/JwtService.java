package com.example.tickets.account;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/**
 * Issues and verifies the signed (HMAC-SHA) login JWT (issue #113): {@code sub} is the customer id,
 * with {@code email}, {@code displayName} and {@code role} claims (role per issue #218, read by the
 * gateway and forwarded as {@code X-User-Role}) and {@code iat}/{@code exp} bounds. Tokens are
 * stateless, so logout is client-side token disposal and verification is signature + exp only
 * (assumption 2). The signing key is derived once at startup, so a missing or too-short secret
 * fails fast instead of failing on the first login.
 */
class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);

    private final SecretKey key;
    private final Duration ttl;

    JwtService(JwtProperties properties) {
        String secret = properties.secret();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "account.jwt.secret must be configured (set ACCOUNT_JWT_SECRET); refusing to start");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.ttl = properties.ttl();
        log.info("JWT signing configured: algorithm={}, ttl={}", key.getAlgorithm(), ttl);
    }

    /**
     * Issues the login token. The {@code role} claim is resolved by the caller at login from the
     * configured organizer list (issue #218) and stays fixed inside the token until it expires.
     */
    String issue(Customer customer, String role) {
        Instant issuedAt = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(customer.getId()))
                .claim("email", customer.getEmail())
                .claim("displayName", customer.getDisplayName())
                .claim("role", role)
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(issuedAt.plus(ttl)))
                .signWith(key)
                .compact();
    }

    /**
     * Signature- and expiry-checks a token; throws {@link io.jsonwebtoken.JwtException} (or a
     * subclass such as {@link io.jsonwebtoken.ExpiredJwtException}) for invalid or expired tokens.
     */
    Claims verify(String token) {
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }

    long expiresInSeconds() {
        return ttl.toSeconds();
    }
}
