package com.example.tickets.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registers customers (req 1.1-1.4) and authenticates them for login (req 2.1-2.3, issue #113).
 * A known e-mail is rejected before inserting, and the unique index on customers.email is the
 * backstop for a concurrent duplicate. Only the BCrypt hash of the password is persisted; the raw
 * password is never logged (N1).
 */
@Service
class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private final CustomerRepository customerRepository;
    private final PasswordEncoder passwordEncoder;

    AccountService(CustomerRepository customerRepository, PasswordEncoder passwordEncoder) {
        this.customerRepository = customerRepository;
        this.passwordEncoder = passwordEncoder;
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
     */
    @Transactional(readOnly = true)
    Customer login(LoginRequest request) {
        Customer customer = customerRepository.findByEmail(request.email()).orElse(null);
        if (customer == null || !passwordEncoder.matches(request.password(), customer.getPasswordHash())) {
            log.warn("Login rejected: invalid credentials");
            throw new InvalidCredentialsException();
        }

        log.info("Logged in account id={} email={}", customer.getId(), customer.getEmail());
        return customer;
    }
}
