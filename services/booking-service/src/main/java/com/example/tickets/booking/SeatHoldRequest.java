package com.example.tickets.booking;

import java.util.List;

/**
 * Body of {@code POST /api/events/{eventId}/seat-hold} - the seat ids of one event that have to be
 * held as a set, mirror of event-service's request contract (#131).
 */
record SeatHoldRequest(List<Long> seats) {
}
