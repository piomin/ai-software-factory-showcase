package com.example.tickets.booking;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verifies the V2 payment columns and the four-valued status enum round-trip through the
 * real schema created by Flyway (V1 + V2) under {@code ddl-auto=validate}. Uses an isolated
 * database so it never disturbs the controller tests' id expectations, and rolls back.
 */
@SpringBootTest
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:bookingrepo;DB_CLOSE_DELAY=-1")
class BookingRepositoryTest {

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Test
    void allFourStatusesWithPaymentFields_persistAndLoad() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 1, 1, 10, 0);
        LocalDateTime expiresAt = LocalDateTime.of(2026, 1, 1, 11, 0);
        BigDecimal amount = new BigDecimal("49.90");

        for (Booking.Status status : Booking.Status.values()) {
            Booking saved = bookingRepository.save(
                    new Booking(null, 100L, "Customer", 2, status, amount, createdAt, expiresAt));
            assertThat(saved.getId()).isNotNull();
        }
        entityManager.flush();
        entityManager.clear();

        for (Booking.Status status : Booking.Status.values()) {
            Booking loaded = bookingRepository.findAll().stream()
                    .filter(b -> b.getStatus() == status)
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No booking persisted for " + status));
            assertThat(loaded.getStatus()).isEqualTo(status);
            assertThat(loaded.getAmount()).isEqualByComparingTo(amount);
            assertThat(loaded.getCreatedAt()).isEqualTo(createdAt);
            assertThat(loaded.getExpiresAt()).isEqualTo(expiresAt);
        }
    }

    @Test
    void findByEventId_returnsEveryStatusOfThatEventOnly() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 1, 1, 10, 0);
        for (Booking.Status status : Booking.Status.values()) {
            bookingRepository.save(new Booking(null, 700L, "Customer", 2, status,
                    new BigDecimal("20.00"), createdAt, createdAt.plusMinutes(15)));
        }
        bookingRepository.save(new Booking(null, 701L, "Other Event", 1, Booking.Status.CONFIRMED,
                new BigDecimal("10.00"), createdAt, createdAt.plusMinutes(15)));
        entityManager.flush();
        entityManager.clear();

        List<Booking> found = bookingRepository.findByEventId(700L);

        assertThat(found).hasSize(4);
        assertThat(found).allSatisfy(booking -> assertThat(booking.getEventId()).isEqualTo(700L));
        assertThat(found).extracting(Booking::getStatus)
                .containsExactlyInAnyOrder(Booking.Status.values());
    }

    /**
     * Negative case: an event without any booking yields an empty list rather than all bookings.
     */
    @Test
    void findByEventId_unknownEvent_returnsEmptyList() {
        bookingRepository.save(new Booking(null, 702L, "Customer", 2, Booking.Status.PENDING_PAYMENT,
                new BigDecimal("20.00"), LocalDateTime.of(2026, 1, 1, 10, 0),
                LocalDateTime.of(2026, 1, 1, 10, 15)));
        entityManager.flush();
        entityManager.clear();

        assertThat(bookingRepository.findByEventId(799L)).isEmpty();
    }

    /**
     * Ownership finder (req 4.2): only the customer's own rows, newest first; rows owned by
     * another customer and legacy rows with a NULL owner are never returned.
     */
    @Test
    void findByCustomerIdOrderByCreatedAtDesc_returnsOwnersRowsNewestFirstExcludingNullOwner() {
        bookingRepository.save(ownedBooking(750L, "Mine old", LocalDateTime.of(2026, 1, 1, 9, 0)));
        bookingRepository.save(ownedBooking(750L, "Mine new", LocalDateTime.of(2026, 1, 3, 9, 0)));
        bookingRepository.save(ownedBooking(751L, "Theirs", LocalDateTime.of(2026, 1, 2, 9, 0)));
        jdbcTemplate.update(
                "INSERT INTO bookings (event_id, customer_name, tickets, status, created_at) "
                        + "VALUES (?,?,?,?,?)",
                703L, "Legacy User", 1, "CONFIRMED", "2026-01-04 09:00:00");
        entityManager.flush();
        entityManager.clear();

        List<Booking> found = bookingRepository.findByCustomerIdOrderByCreatedAtDesc(750L);

        assertThat(found).extracting(Booking::getCustomerName)
                .containsExactly("Mine new", "Mine old");
        assertThat(found).allSatisfy(booking ->
                assertThat(booking.getCustomerId()).isEqualTo(750L));
    }

    /**
     * Negative case: a customer without any booking gets an empty list, not the legacy
     * owner-less rows.
     */
    @Test
    void findByCustomerIdOrderByCreatedAtDesc_customerWithoutBookings_returnsEmptyList() {
        jdbcTemplate.update(
                "INSERT INTO bookings (event_id, customer_name, tickets, status, created_at) "
                        + "VALUES (?,?,?,?,?)",
                704L, "Legacy User", 1, "CONFIRMED", "2026-01-01 09:00:00");
        entityManager.flush();
        entityManager.clear();

        assertThat(bookingRepository.findByCustomerIdOrderByCreatedAtDesc(799L)).isEmpty();
    }

    private Booking ownedBooking(long customerId, String name, LocalDateTime createdAt) {
        Booking booking = new Booking(null, 705L, name, 1, Booking.Status.CONFIRMED,
                new BigDecimal("10.00"), createdAt, null);
        booking.setCustomerId(customerId);
        return booking;
    }

    /**
     * The locked query selects exactly the rows of {@code findByEventId}; the lock itself cannot be
     * observed from a single session, so this only pins the selected rows and the other event's
     * exclusion (see BookingService.cancelForEventSweep, which locks one booking at a time).
     */
    @Test
    void findByEventIdForUpdate_selectsTheSameRowsAsFindByEventId() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 1, 1, 10, 0);
        for (Booking.Status status : Booking.Status.values()) {
            bookingRepository.save(new Booking(null, 710L, "Customer", 2, status,
                    new BigDecimal("20.00"), createdAt, createdAt.plusMinutes(15)));
        }
        bookingRepository.save(new Booking(null, 711L, "Other Event", 1, Booking.Status.PENDING_PAYMENT,
                new BigDecimal("10.00"), createdAt, createdAt.plusMinutes(15)));
        entityManager.flush();
        entityManager.clear();

        List<Booking> locked = bookingRepository.findByEventIdForUpdate(710L);

        assertThat(locked).extracting(Booking::getId)
                .containsExactlyInAnyOrderElementsOf(
                        bookingRepository.findByEventId(710L).stream().map(Booking::getId).toList());
        assertThat(locked).allSatisfy(booking -> assertThat(booking.getEventId()).isEqualTo(710L));
    }

    @Test
    void findStatusById_readsTheStoredStatusAndIgnoresUnknownIds() {
        Booking saved = bookingRepository.save(new Booking(null, 720L, "Customer", 2,
                Booking.Status.PENDING_PAYMENT, new BigDecimal("20.00"),
                LocalDateTime.of(2026, 1, 1, 10, 0), LocalDateTime.of(2026, 1, 1, 10, 15)));
        entityManager.flush();
        entityManager.clear();

        assertThat(bookingRepository.findStatusById(saved.getId()))
                .contains(Booking.Status.PENDING_PAYMENT);
        assertThat(bookingRepository.findStatusById(999_999L)).isEmpty();
    }

    @Test
    void legacyConfirmedRowWithoutAmount_loadsWithNullPaymentFields() {
        jdbcTemplate.update(
                "INSERT INTO bookings (id, event_id, customer_name, tickets, status) VALUES (?,?,?,?,?)",
                9001L, 42L, "Legacy User", 5, "CONFIRMED");
        entityManager.clear();

        Optional<Booking> loaded = bookingRepository.findById(9001L);

        assertThat(loaded).isPresent();
        Booking booking = loaded.get();
        assertThat(booking.getStatus()).isEqualTo(Booking.Status.CONFIRMED);
        assertThat(booking.getAmount()).isNull();
        assertThat(booking.getCreatedAt()).isNull();
        assertThat(booking.getExpiresAt()).isNull();
    }

    @Test
    void unknownStatusValue_cannotBeReadBackAsBookingStatus() {
        jdbcTemplate.update(
                "INSERT INTO bookings (id, event_id, customer_name, tickets, status) VALUES (?,?,?,?,?)",
                9002L, 43L, "Bad Row", 1, "NOT_A_REAL_STATUS");
        entityManager.clear();

        assertThrows(Throwable.class, () -> bookingRepository.findById(9002L).orElseThrow());
    }
}
