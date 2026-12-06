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

    @Modifying
    @Transactional
    @Query("UPDATE Event e SET e.availableTickets = e.availableTickets - :tickets WHERE e.id = :id AND e.availableTickets >= :tickets")
    int decreaseAvailableTickets(long id, int tickets);

    @Modifying
    @Transactional
    @Query("UPDATE Event e SET e.availableTickets = e.availableTickets + :tickets WHERE e.id = :id")
    int increaseAvailableTickets(long id, int tickets);
}
