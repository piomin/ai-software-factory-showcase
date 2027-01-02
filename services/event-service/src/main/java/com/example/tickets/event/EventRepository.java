package com.example.tickets.event;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Optional;

public interface EventRepository extends JpaRepository<Event, Long> {

    List<Event> findAll();

    /**
     * Events the public may browse. DRAFT and CANCELLED rows are excluded by the query itself, so
     * no caller (and no client) can ever see or hide them afterwards.
     */
    @Query("""
            SELECT e FROM Event e
            WHERE e.status IN (com.example.tickets.event.EventStatus.PUBLISHED,
                               com.example.tickets.event.EventStatus.FINISHED)
            ORDER BY e.id
            """)
    List<Event> findPublicEvents();

    /**
     * Single browsable event: a DRAFT or CANCELLED row is indistinguishable from a missing one,
     * so it is reported as absent and answered with the same 404.
     */
    @Query("""
            SELECT e FROM Event e
            WHERE e.id = :id
              AND e.status IN (com.example.tickets.event.EventStatus.PUBLISHED,
                               com.example.tickets.event.EventStatus.FINISHED)
            """)
    Optional<Event> findPublicById(long id);

    /**
     * Every event owned by the organizer, regardless of status (issue #158, req 4.1). Ordered by
     * start date-time newest first, {@code id} as a tie-breaker so the order is stable. A seeded
     * row with {@code owner_id IS NULL} never matches, which is exactly what makes it invisible to
     * every caller (req 4.3).
     */
    @Query("""
            SELECT e FROM Event e
            WHERE e.ownerId = :ownerId
            ORDER BY e.startsAt DESC, e.id DESC
            """)
    List<Event> findOwnedEvents(long ownerId);

    /**
     * Single owned event: a foreign owner, a seeded row whose {@code owner_id} is {@code NULL} and
     * an unknown id all yield an empty result, so the caller cannot tell them apart and every one
     * of them is answered with the same 404 (issue #158, req 4.3).
     */
    @Query("""
            SELECT e FROM Event e
            WHERE e.id = :id
              AND e.ownerId = :ownerId
            """)
    Optional<Event> findOwnedById(long id, long ownerId);

    /**
     * Reserves {@code tickets} atomically: both {@code available_tickets} and {@code sold_tickets}
     * move in the same statement, guarded by {@code availableTickets >= :tickets} so a race never
     * sells more than the pool holds (issue #158).
     */
    @Modifying
    @Transactional
    @Query("UPDATE Event e SET e.availableTickets = e.availableTickets - :tickets, "
            + "e.soldTickets = e.soldTickets + :tickets "
            + "WHERE e.id = :id AND e.availableTickets >= :tickets")
    int decreaseAvailableTickets(long id, int tickets);

    /**
     * Gives {@code tickets} back on a release, again in a single statement, with {@code sold_tickets}
     * clamped at zero so a release of an event whose sold counter was never incremented can never
     * drive it negative (issue #158).
     */
    @Modifying
    @Transactional
    @Query("UPDATE Event e SET e.availableTickets = e.availableTickets + :tickets, "
            + "e.soldTickets = CASE WHEN e.soldTickets >= :tickets THEN e.soldTickets - :tickets ELSE 0 END "
            + "WHERE e.id = :id")
    int increaseAvailableTickets(long id, int tickets);
}
