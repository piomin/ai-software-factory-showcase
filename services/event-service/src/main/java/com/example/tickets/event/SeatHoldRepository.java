package com.example.tickets.event;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SeatHoldRepository extends JpaRepository<SeatHold, String> {

    /**
     * Whether at least one seat hold was ever issued for the event, regardless of whether its seats
     * were later released. Deleting a draft has to refuse while any hold exists so an open
     * reservation is never orphaned by the row behind it (issue #168, req 4.7). Backed by the
     * {@code ix_seat_holds_event_id} index on {@code seat_holds.event_id}.
     */
    boolean existsByEventId(long eventId);
}
