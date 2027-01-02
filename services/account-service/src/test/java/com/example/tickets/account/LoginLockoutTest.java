package com.example.tickets.account;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Brute-force lockout (issue #116, req 97): five consecutive failures lock the account for five
 * minutes, during which the password is never compared and the generic 401 carries a {@code
 * Retry-After} header. The {@link java.time.Clock} bean is mocked so the five-minute window is
 * advanced instantly instead of slept, following {@code BookingControllerTest}.
 */
@SpringBootTest
class LoginLockoutTest {

    private static final String PASSWORD = "sup3rSecretPassword";
    private static final String WRONG_PASSWORD = "wrongButLongEnough1";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private java.time.Clock clock;

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T12:00:00Z"));

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        now.set(Instant.parse("2026-01-01T12:00:00Z"));
        when(clock.instant()).thenAnswer(invocation -> now.get());
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }

    private Customer registerCustomer(String email) {
        return customerRepository.save(
                new Customer(email, "Ada", passwordEncoder.encode(PASSWORD)));
    }

    private static String loginJson(String email, String password) {
        return """
                {"email": "%s", "password": "%s"}
                """.formatted(email, password);
    }

    private void attemptLogin(String email, String password) throws Exception {
        mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(email, password)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void afterFiveWrongAttempts_sixthAttemptWithCorrectPasswordIsStillRejectedWithRetryAfter() throws Exception {
        registerCustomer("lockout-threshold@example.com");
        for (int attempt = 0; attempt < 5; attempt++) {
            attemptLogin("lockout-threshold@example.com", WRONG_PASSWORD);
        }

        mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("lockout-threshold@example.com", PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Retry-After", "300"));
    }

    @Test
    void afterLockoutExpires_correctPasswordIsAcceptedAgain() throws Exception {
        registerCustomer("lockout-expires@example.com");
        for (int attempt = 0; attempt < 5; attempt++) {
            attemptLogin("lockout-expires@example.com", WRONG_PASSWORD);
        }

        now.updateAndGet(instant -> instant.plus(Duration.ofMinutes(5)));

        mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("lockout-expires@example.com", PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void failedAttemptsBelowThreshold_stillAllowTheNextLogin() throws Exception {
        Customer customer = registerCustomer("below-threshold@example.com");
        for (int attempt = 0; attempt < 3; attempt++) {
            attemptLogin("below-threshold@example.com", WRONG_PASSWORD);
        }

        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getFailedAttempts()).isEqualTo(3);
        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getLockedUntil()).isNull();

        mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("below-threshold@example.com", PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void successfulLoginClearsFailedAttemptsAndLockedUntil() throws Exception {
        Customer customer = registerCustomer("clears-counters@example.com");
        for (int attempt = 0; attempt < 2; attempt++) {
            attemptLogin("clears-counters@example.com", WRONG_PASSWORD);
        }
        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getFailedAttempts()).isEqualTo(2);

        mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("clears-counters@example.com", PASSWORD)))
                .andExpect(status().isOk());

        Customer stored = customerRepository.findById(customer.getId()).orElseThrow();
        assertThat(stored.getFailedAttempts()).isZero();
        assertThat(stored.getLockedUntil()).isNull();
    }
}
