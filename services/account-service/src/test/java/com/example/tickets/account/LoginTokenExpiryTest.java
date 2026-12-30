package com.example.tickets.account;

import io.jsonwebtoken.ExpiredJwtException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The expiry bound in the token is real, not decoration: with {@code account.jwt.ttl=0s} the
 * {@code exp} equals the {@code iat}, so verification must reject the token moments later.
 */
@SpringBootTest(properties = "account.jwt.ttl=0s")
class LoginTokenExpiryTest {

    @Autowired
    private JwtService jwtService;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void tokenIssuedWithZeroTtl_failsVerification() throws Exception {
        Customer customer = customerRepository.save(
                new Customer("expire@example.com", "Ada", passwordEncoder.encode("sup3rSecretPassword")));

        String token = jwtService.issue(customer, AuthProperties.ROLE_CUSTOMER);
        assertThat(jwtService.expiresInSeconds()).isZero();

        Thread.sleep(1_500);

        assertThrows(ExpiredJwtException.class, () -> jwtService.verify(token));
    }
}
