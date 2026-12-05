package com.example.tickets.account;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/**
 * Issues short-lived HS256 tokens (req 1.2): {@code sub} is the e-mail, {@code role} the resolved
 * role and {@code exp} the configured lifetime. Signing material comes from
 * {@code accounts.jwt.secret} only - nothing but the HMAC key is exposed by this service.
 */
@Service
class JwtTokenIssuer {

    private static final Logger log = LoggerFactory.getLogger(JwtTokenIssuer.class);

    /** Minimum HS256 key length in bytes, per RFC 7518. */
    private static final int MIN_KEY_BYTES = 32;

    private final byte[] signingKey;
    private final Duration ttl;

    JwtTokenIssuer(AccountsProperties accountsProperties) {
        this.signingKey = signingKey(accountsProperties.jwt().secret());
        this.ttl = accountsProperties.jwt().ttl();
    }

    String issue(String email, AccountRole role) {
        Instant issuedAt = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(email)
                .claim("role", role.name())
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(issuedAt.plus(ttl)))
                .build();

        SignedJWT token = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims);
        try {
            token.sign(new MACSigner(signingKey));
        } catch (JOSEException ex) {
            // The key length is fixed by signingKey(), so this is a JVM problem, not a client one.
            throw new IllegalStateException("Could not sign the login token", ex);
        }

        log.info("Issued login token with role {} valid for {}s", role, ttl.toSeconds());
        return token.serialize();
    }

    /**
     * RFC 7518 requires at least 256 key bits for HS256, so a configured secret of that size is used
     * as the HMAC key as it stands. A shorter one is stretched with SHA-256 instead of letting every
     * login fail at runtime: a short secret then stays a misconfiguration, not an outage.
     */
    static byte[] signingKey(String secret) {
        byte[] raw = secret.getBytes(StandardCharsets.UTF_8);
        return raw.length >= MIN_KEY_BYTES ? raw : sha256(raw);
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required to sign login tokens", ex);
        }
    }
}
