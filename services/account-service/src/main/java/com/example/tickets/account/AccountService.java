package com.example.tickets.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * Registers customers (req 1.1-1.4) and authenticates them for login (req 2.1-2.3, issue #113).
 * A known e-mail is rejected before inserting, and the unique index on customers.email is the
 * backstop for a concurrent duplicate. Only the BCrypt hash of the password is persisted; the raw
 * password is never logged (N1).
 */
@Service
class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final Duration LOCKOUT_DURATION = Duration.ofMinutes(5);

    private final CustomerRepository customerRepository;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    AccountService(CustomerRepository customerRepository, PasswordEncoder passwordEncoder, Clock clock) {
        this.customerRepository = customerRepository;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    @Transactional
    Customer register(RegisterRequest request) {
        if (customerRepository.existsByEmail(request.email())) {
            log.warn("Registration rejected: e-mail already registered");
            throw new DuplicateEmailException();
        }

        Customer customer;
        try {
            customer = customerRepository.save(new Customer(
                    request.email(), request.displayName(), passwordEncoder.encode(request.password())));
        } catch (DataIntegrityViolationException ex) {
            // Lost the race against a concurrent registration of the same e-mail.
            log.warn("Registration rejected: unique index violation on e-mail");
            throw new DuplicateEmailException();
        }

        log.info("Registered account id={} email={}", customer.getId(), customer.getEmail());
        return customer;
    }

    /**
     * Unknown e-mail and a wrong password take the same path and raise the same exception (req 2.3),
     * so the error response cannot be used to enumerate accounts; the failure log names neither the
     * e-mail nor the password.
     *
     * <p>Brute-force lockout (issue #116, req 97): each wrong password increments {@code
     * failedAttempts}; on the fifth consecutive failure the account is locked for {@link
     * #LOCKOUT_DURATION} and the counter is reset. While the lock is in force the password is never
     * compared and {@link AccountLockedException} is raised. A successful login clears both
     * counters. The transaction is not read-only and must not roll back on the credential
     * exceptions, otherwise the counter update would be discarded before the 401 is returned.
     */
    @Transactional(noRollbackFor = InvalidCredentialsException.class)
    Customer login(LoginRequest request) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), clock.getZone());
        Customer customer = customerRepository.findByEmail(request.email()).orElse(null);
        if (customer == null) {
            log.warn("Login rejected: invalid credentials");
            throw new InvalidCredentialsException();
        }

        if (customer.getLockedUntil() != null && customer.getLockedUntil().isAfter(now)) {
            long retryAfterSeconds = Math.max(1, Duration.between(now, customer.getLockedUntil()).getSeconds());
            log.warn("Login rejected: account locked");
            throw new AccountLockedException(retryAfterSeconds);
        }

        if (!passwordEncoder.matches(request.password(), customer.getPasswordHash())) {
            int failedAttempts = customer.getFailedAttempts() + 1;
            if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
                customer.setFailedAttempts(0);
                customer.setLockedUntil(now.plus(LOCKOUT_DURATION));
            } else {
                customer.setFailedAttempts(failedAttempts);
            }
            log.warn("Login rejected: invalid credentials");
            throw new InvalidCredentialsException();
        }

        customer.setFailedAttempts(0);
        customer.setLockedUntil(null);
        log.info("Logged in account id={} email={}", customer.getId(), customer.getEmail());
        return customer;
    }
}
