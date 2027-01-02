package com.example.tickets.account;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Startup fails fast when the signing secret is unusable: blank (the default when
 * ACCOUNT_JWT_SECRET is not injected) or too weak for HMAC-SHA. The secret values here are
 * test-only fixtures.
 */
class JwtSecretStartupTest {

    private static final String TEST_SECRET = "test-only-signing-secret-for-account-service-tests-4f9d";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(JwtConfiguration.class);

    @Test
    void contextFailsWhenSecretIsBlank() {
        runner.withPropertyValues("account.jwt.secret=", "account.jwt.ttl=1h")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .rootCause()
                            .hasMessageContaining("account.jwt.secret");
                });
    }

    @Test
    void contextFailsWhenSecretIsTooShortForHmacSha() {
        runner.withPropertyValues("account.jwt.secret=too-short", "account.jwt.ttl=1h")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).isNotNull();
                });
    }

    @Test
    void contextStartsAndJwtServiceIssuesVerifiableTokenWhenSecretIsPresent() {
        runner.withPropertyValues("account.jwt.secret=" + TEST_SECRET, "account.jwt.ttl=1h")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(JwtService.class);
                    JwtService jwtService = context.getBean(JwtService.class);
                    String token = jwtService.issue(
                            new Customer(7L, "ada@example.com", "Ada", "irrelevant", 0, null),
                            AuthProperties.ROLE_CUSTOMER);
                    assertThat(jwtService.verify(token).getSubject()).isEqualTo("7");
                    assertThat(jwtService.expiresInSeconds()).isEqualTo(3600);
                });
    }
}
