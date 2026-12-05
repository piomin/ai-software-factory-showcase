package com.example.tickets.account;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Exercises the customers table created by Flyway (V1) under {@code ddl-auto=validate}, so the
 * entity mapping and the schema are proven to agree. Runs on the embedded test database and
 * each test rolls back in its transaction.
 */
@DataJpaTest
class CustomerRepositoryTest {

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void saveCustomer_thenFindsByEmailWithDefaults() {
        Customer saved = customerRepository.save(
                new Customer(null, "ada@example.com", "Ada", "sha256:abc123", 0, null));

        assertThat(saved.getId()).isNotNull();
        entityManager.flush();
        entityManager.clear();

        Optional<Customer> loaded = customerRepository.findByEmail("ada@example.com");

        assertThat(loaded).isPresent();
        Customer customer = loaded.get();
        assertThat(customer.getId()).isEqualTo(saved.getId());
        assertThat(customer.getDisplayName()).isEqualTo("Ada");
        assertThat(customer.getPasswordHash()).isEqualTo("sha256:abc123");
        assertThat(customer.getFailedAttempts()).isZero();
        assertThat(customer.getLockedUntil()).isNull();
    }

    @Test
    void existingEmail_isRejectedByUniqueIndexAndReportedByExistsByEmail() {
        customerRepository.save(new Customer(null, "ada@example.com", "Ada", "sha256:abc123", 0, null));
        entityManager.flush();

        assertThat(customerRepository.existsByEmail("ada@example.com")).isTrue();
        assertThat(customerRepository.existsByEmail("nobody@example.com")).isFalse();

        // Identity generation inserts on save, so the unique index violation surfaces there.
        assertThrows(DataIntegrityViolationException.class, () ->
                customerRepository.save(new Customer(null, "ada@example.com", "Ada Clone", "sha256:def456", 0, null)));
    }

    @Test
    void entityStoresOnlyPasswordHash_neverAPlainPasswordField() {
        assertThat(Arrays.stream(Customer.class.getDeclaredFields()).map(Field::getName))
                .contains("passwordHash")
                .doesNotContain("password");
    }
}
