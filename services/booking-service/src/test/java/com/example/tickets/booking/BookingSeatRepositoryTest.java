package com.example.tickets.booking;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the {@code booking_seats} table created by Flyway V5: every {@link BookingSeat} field
 * round-trips under {@code ddl-auto=validate} and the two finders select exactly the rows of the
 * requested bookings, oldest seat first. Isolated database, and rolled back.
 */
@SpringBootTest
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:bookingseatrepo;DB_CLOSE_DELAY=-1")
class BookingSeatRepositoryTest {

    @Autowired
    private BookingSeatRepository bookingSeatRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void bookedSeats_persistAndLoadInHoldOrder() {
        Booking booking = saveBooking(900L);
        bookingSeatRepository.save(new BookingSeat(null, booking.getId(), 9101L, "Parterre", "A", 1,
                new BigDecimal("40.00"), "hold-a"));
        bookingSeatRepository.save(new BookingSeat(null, booking.getId(), 9102L, "Parterre", "A", 2,
                new BigDecimal("45.50"), "hold-a"));
        entityManager.flush();
        entityManager.clear();

        List<BookingSeat> seats = bookingSeatRepository.findByBookingIdOrderByIdAsc(booking.getId());

        assertThat(seats).extracting(BookingSeat::getSeatId).containsExactly(9101L, 9102L);
        BookingSeat first = seats.get(0);
        assertThat(first.getBookingId()).isEqualTo(booking.getId());
        assertThat(first.getSectorName()).isEqualTo("Parterre");
        assertThat(first.getRowLabel()).isEqualTo("A");
        assertThat(first.getNumber()).isEqualTo(1);
        assertThat(first.getPrice()).isEqualByComparingTo("40.00");
        assertThat(first.getHoldReference()).isEqualTo("hold-a");
        assertThat(seats.get(1).getPrice()).isEqualByComparingTo("45.50");
    }

    /**
     * Negative case: the seats of another booking stay out of the result, and a booking without
     * seat rows - a legacy quantity reservation (assumption 5) - reads back empty instead of
     * falling back to some other booking's seats.
     */
    @Test
    void findByBookingId_returnsOnlyTheRequestedBookingAndNothingForLegacyOnes() {
        Booking mine = saveBooking(901L);
        Booking theirs = saveBooking(902L);
        Booking legacy = saveBooking(903L);
        bookingSeatRepository.save(new BookingSeat(null, mine.getId(), 9201L, "Tribune", "C", 4,
                new BigDecimal("30.00"), "hold-b"));
        bookingSeatRepository.save(new BookingSeat(null, theirs.getId(), 9202L, "Tribune", "C", 5,
                new BigDecimal("30.00"), "hold-c"));
        entityManager.flush();
        entityManager.clear();

        assertThat(bookingSeatRepository.findByBookingIdOrderByIdAsc(mine.getId()))
                .extracting(BookingSeat::getSeatId).containsExactly(9201L);
        assertThat(bookingSeatRepository.findByBookingIdOrderByIdAsc(legacy.getId())).isEmpty();
        assertThat(bookingSeatRepository.findByBookingIdOrderByIdAsc(999_999L)).isEmpty();
    }

    @Test
    void findByBookingIdIn_groupsTheSeatsOfEveryRequestedBooking() {
        Booking first = saveBooking(904L);
        Booking second = saveBooking(905L);
        Booking other = saveBooking(906L);
        bookingSeatRepository.save(new BookingSeat(null, first.getId(), 9301L, "Parkett", "B", 1,
                new BigDecimal("20.00"), "hold-d"));
        bookingSeatRepository.save(new BookingSeat(null, second.getId(), 9302L, "Parkett", "B", 2,
                new BigDecimal("20.00"), "hold-e"));
        bookingSeatRepository.save(new BookingSeat(null, other.getId(), 9303L, "Parkett", "B", 3,
                new BigDecimal("20.00"), "hold-f"));
        entityManager.flush();
        entityManager.clear();

        List<BookingSeat> seats = bookingSeatRepository.findByBookingIdInOrderByIdAsc(
                List.of(first.getId(), second.getId()));

        assertThat(seats).extracting(BookingSeat::getSeatId).containsExactly(9301L, 9302L);
        assertThat(seats).allSatisfy(seat -> assertThat(seat.getBookingId())
                .isIn(first.getId(), second.getId()));
    }

    private Booking saveBooking(long eventId) {
        LocalDateTime createdAt = LocalDateTime.of(2026, 1, 1, 10, 0);
        return bookingRepository.save(new Booking(null, eventId, "Customer", 2,
                Booking.Status.PENDING_PAYMENT, new BigDecimal("80.00"), createdAt,
                createdAt.plusMinutes(15)));
    }
}
