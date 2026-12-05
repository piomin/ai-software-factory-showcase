package com.example.tickets.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registers customers (req 1.1-1.4). A known e-mail is rejected before inserting, and the unique
 * index on customers.email is the backstop for a concurrent duplicate. Only the BCrypt hash of the
 * password is persisted; the raw password is never logged (N1).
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
}
