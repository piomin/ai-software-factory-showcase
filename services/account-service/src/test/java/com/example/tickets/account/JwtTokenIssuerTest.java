package com.example.tickets.account;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Token shape and signing key handling on its own, without a web context: the claims clients and the
 * gateway rely on, and the fact that any configured secret - even a too short one - can sign.
 */
class JwtTokenIssuerTest {

    private static final String LONG_SECRET = "at-least-256-bits-long-hs256-secret-key-for-account-tests";

    private static JwtTokenIssuer issuerWith(String secret, Duration ttl) {
        return new JwtTokenIssuer(new AccountsProperties(List.of(), List.of(),
                new AccountsProperties.Jwt(secret, ttl)));
    }

    @Test
    void tokenCarriesSubRoleAndExpiry_andIsSignedWithTheConfiguredSecretAsItStands() throws Exception {
        JwtTokenIssuer issuer = issuerWith(LONG_SECRET, Duration.ofMinutes(2));

        SignedJWT token = SignedJWT.parse(issuer.issue("ada@example.com", AccountRole.ORGANIZER));

        assertThat(token.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.HS256);
        assertThat(token.verify(new MACVerifier(LONG_SECRET))).as("HS256 key is the property value").isTrue();

        JWTClaimsSet claims = token.getJWTClaimsSet();
        assertThat(claims.getSubject()).isEqualTo("ada@example.com");
        assertThat(claims.getStringClaim("role")).isEqualTo("ORGANIZER");
        assertThat(claims.getExpirationTime()).isAfter(claims.getIssueTime());
    }

    @Test
    void longSecretIsUsedAsKeyVerbatim_shortSecretIsStretchedTo256Bits() throws Exception {
        assertThat(JwtTokenIssuer.signingKey(LONG_SECRET))
                .isEqualTo(LONG_SECRET.getBytes(StandardCharsets.UTF_8));
        assertThat(JwtTokenIssuer.signingKey("too-short")).hasSize(32);

        assertThat(issuerWith("too-short", Duration.ofMinutes(2)).issue("ada@example.com", AccountRole.CUSTOMER))
                .isNotBlank();
    }

    @Test
    void missingTokenConfigurationStillSigns() {
        JwtTokenIssuer issuer = new JwtTokenIssuer(new AccountsProperties(null, null, null));

        assertThat(issuer.issue("ada@example.com", AccountRole.CUSTOMER)).isNotBlank();
    }
}
