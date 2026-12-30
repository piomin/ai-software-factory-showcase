package com.example.tickets.booking;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TicketRepository extends JpaRepository<Ticket, Long> {

    Optional<Ticket> findByCode(String code);

    /**
     * Booking a code belongs to, but only when the code exists <em>and</em> is a ticket of the given
     * event (#248, 5.5): an unknown code and a code of another event come back empty and the caller
     * turns both into the identical "ticket not found for this event" answer. A scalar projection
     * deliberately: it never puts the {@link Ticket} into the persistence context, so the caller can
     * still lock the booking row and load the entity freshly afterwards without risking a stale copy
     * (shared booking lock, N2).
     */
    @Query("select t.bookingId from Ticket t where t.code = :code and t.eventId = :eventId")
    Optional<Long> findBookingIdByCodeAndEventId(@Param("code") String code, @Param("eventId") long eventId);

    List<Ticket> findByBookingId(long bookingId);

    List<Ticket> findByBookingIdAndStatus(long bookingId, TicketStatus status);

    List<Ticket> findByEventId(long eventId);

    /** Organizer ticket list (#251): a stable id order so paging-free consumers see a consistent list. */
    List<Ticket> findByEventIdOrderByIdAsc(long eventId);

    /** Per-status counters of one event (#251, req 5.6); VOID is asked for by no caller - it is excluded. */
    long countByEventIdAndStatus(long eventId, TicketStatus status);

    boolean existsByBookingId(long bookingId);
}
