package com.example.tickets.booking;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verifies the tickets table created by Flyway (V6) round-trips every {@link Ticket} field under
 * {@code ddl-auto=validate}, including the unique code constraint and the nullable seat /
 * check-in columns. Uses an isolated database so it never disturbs the other tests' id
 * expectations, and rolls back.
 */
@SpringBootTest
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:ticketrepo;DB_CLOSE_DELAY=-1")
class TicketRepositoryTest {

    @Autowired
    private TicketRepository ticketRepository;

    @Autowired
    private TicketCodeGenerator ticketCodeGenerator;

    @Autowired
    private EntityManager entityManager;

    @Test
    void allFieldsWithEveryStatus_persistAndLoad() {
        LocalDateTime issuedAt = LocalDateTime.of(2026, 3, 1, 9, 0);
        LocalDateTime checkedInAt = LocalDateTime.of(2026, 3, 10, 18, 30);

        Ticket fresh = new Ticket(null, ticketCodeGenerator.generate(), 800L, 42L, "A12",
                TicketStatus.VALID, issuedAt, null, null, "Ada Lovelace");
        Ticket checkedIn = new Ticket(null, ticketCodeGenerator.generate(), 800L, 42L, "B7",
                TicketStatus.USED, issuedAt, checkedInAt, 9L, "Grace Hopper");
        Ticket voided = new Ticket(null, ticketCodeGenerator.generate(), 801L, 42L, "C3",
                TicketStatus.VOID, issuedAt, null, null, "Alan Turing");

        for (Ticket ticket : List.of(fresh, checkedIn, voided)) {
            assertThat(ticketRepository.save(ticket).getId()).isNotNull();
        }
        entityManager.flush();
        entityManager.clear();

        Ticket loadedFresh = ticketRepository.findByCode(fresh.getCode()).orElseThrow();
        assertThat(loadedFresh.getBookingId()).isEqualTo(800L);
        assertThat(loadedFresh.getEventId()).isEqualTo(42L);
        assertThat(loadedFresh.getSeatLabel()).isEqualTo("A12");
        assertThat(loadedFresh.getStatus()).isEqualTo(TicketStatus.VALID);
        assertThat(loadedFresh.getIssuedAt()).isEqualTo(issuedAt);
        assertThat(loadedFresh.getCheckedInAt()).isNull();
        assertThat(loadedFresh.getCheckedInBy()).isNull();
        assertThat(loadedFresh.getGuestName()).isEqualTo("Ada Lovelace");

        Ticket loadedCheckedIn = ticketRepository.findByCode(checkedIn.getCode()).orElseThrow();
        assertThat(loadedCheckedIn.getStatus()).isEqualTo(TicketStatus.USED);
        assertThat(loadedCheckedIn.getCheckedInAt()).isEqualTo(checkedInAt);
        assertThat(loadedCheckedIn.getCheckedInBy()).isEqualTo(9L);

        Ticket loadedVoid = ticketRepository.findByCode(voided.getCode()).orElseThrow();
        assertThat(loadedVoid.getStatus()).isEqualTo(TicketStatus.VOID);
        assertThat(loadedVoid.getCheckedInAt()).isNull();
        assertThat(loadedVoid.getCheckedInBy()).isNull();
    }

    /**
     * Count-based reservations (assumption 5) have no seat: the ticket must persist and come back
     * with a NULL seat label while every required field stays filled.
     */
    @Test
    void countBasedReservation_ticketPersistsWithNullSeatLabel() {
        Ticket ticket = new Ticket(null, ticketCodeGenerator.generate(), 810L, 43L, null,
                TicketStatus.VALID, LocalDateTime.of(2026, 3, 2, 10, 0), null, null, "Katherine Johnson");
        ticketRepository.save(ticket);
        entityManager.flush();
        entityManager.clear();

        Ticket loaded = ticketRepository.findByCode(ticket.getCode()).orElseThrow();

        assertThat(loaded.getSeatLabel()).isNull();
        assertThat(loaded.getGuestName()).isEqualTo("Katherine Johnson");
    }

    @Test
    void findByBookingIdAndEventId_returnOnlyMatchingRows_existsByBookingIdFollows() {
        String codeA = ticketCodeGenerator.generate();
        ticketRepository.save(new Ticket(null, codeA, 820L, 44L, "A1",
                TicketStatus.VALID, LocalDateTime.of(2026, 3, 3, 9, 0), null, null, "Ada Lovelace"));
        ticketRepository.save(new Ticket(null, ticketCodeGenerator.generate(), 820L, 44L, "A2",
                TicketStatus.VOID, LocalDateTime.of(2026, 3, 3, 9, 0), null, null, "Ada Lovelace"));
        ticketRepository.save(new Ticket(null, ticketCodeGenerator.generate(), 821L, 45L, null,
                TicketStatus.USED, LocalDateTime.of(2026, 3, 3, 9, 30),
                LocalDateTime.of(2026, 3, 12, 17, 0), 9L, "Grace Hopper"));
        entityManager.flush();
        entityManager.clear();

        List<Ticket> forBooking = ticketRepository.findByBookingId(820L);
        assertThat(forBooking).hasSize(2)
                .allSatisfy(t -> assertThat(t.getBookingId()).isEqualTo(820L));

        List<Ticket> forEvent = ticketRepository.findByEventId(44L);
        assertThat(forEvent).hasSize(2)
                .allSatisfy(t -> assertThat(t.getEventId()).isEqualTo(44L));

        assertThat(ticketRepository.existsByBookingId(820L)).isTrue();
    }

    /**
     * Negative case: unknown code/booking/event must come back empty or false, never a stray row.
     */
    @Test
    void lookupsForUnknownCodeBookingEvent_returnEmptyFalse() {
        ticketRepository.save(new Ticket(null, ticketCodeGenerator.generate(), 830L, 46L, "D4",
                TicketStatus.VALID, LocalDateTime.of(2026, 3, 4, 9, 0), null, null, "Ada Lovelace"));
        entityManager.flush();
        entityManager.clear();

        assertThat(ticketRepository.findByCode("no-such-code")).isEmpty();
        assertThat(ticketRepository.findByBookingId(999_999L)).isEmpty();
        assertThat(ticketRepository.findByEventId(999_999L)).isEmpty();
        assertThat(ticketRepository.existsByBookingId(999_999L)).isFalse();
    }

    /**
     * Negative case: the V6 unique constraint on {@code code} must reject a second ticket reusing
     * an issued code (req 2.2 — codes are unique across the whole table, not just per booking).
     */
    @Test
    void duplicateCode_isRejectedByUniqueConstraint() {
        String code = ticketCodeGenerator.generate();
        ticketRepository.save(new Ticket(null, code, 840L, 47L, "E1",
                TicketStatus.VALID, LocalDateTime.of(2026, 3, 5, 9, 0), null, null, "Ada Lovelace"));
        entityManager.flush();

        assertThrows(DataIntegrityViolationException.class, () -> {
            ticketRepository.saveAndFlush(new Ticket(null, code, 841L, 47L, "E2",
                    TicketStatus.VALID, LocalDateTime.of(2026, 3, 5, 9, 0), null, null, "Grace Hopper"));
        });
    }

    /**
     * Req 2.2/N5: the code is the outward secret of a ticket, so it must never leak through logs
     * or {@code toString}.
     */
    @Test
    void toString_doesNotExposeTheTicketCode() {
        Ticket ticket = new Ticket(null, ticketCodeGenerator.generate(), 850L, 48L, "F1",
                TicketStatus.VALID, LocalDateTime.of(2026, 3, 6, 9, 0), null, null, "Ada Lovelace");
        ticketRepository.save(ticket);
        entityManager.flush();
        entityManager.clear();

        Ticket loaded = ticketRepository.findByBookingId(850L).get(0);

        assertThat(loaded.toString()).doesNotContain(ticket.getCode());
    }
}
