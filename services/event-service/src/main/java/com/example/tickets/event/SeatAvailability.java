package com.example.tickets.event;

/**
 * Aggregate seat counts for one event, produced by a grouped COUNT query so that
 * availability can be derived without loading seat rows.
 */
public record SeatAvailability(Long eventId, Long totalSeats, Long freeSeats) {
}
