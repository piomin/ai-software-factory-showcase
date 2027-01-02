package com.example.tickets.event;

/**
 * The answer of booking-service's internal cancellation sweep of one event, as event-service reads it
 * (issue #174, req 5.2-5.5). Only {@link #complete()} decides what event-service does next - the
 * counters are carried for the log line, so an operator can see what the sweep actually did.
 *
 * @param eventId          the event whose reservations were swept
 * @param cancelledPending PENDING_PAYMENT reservations released and moved to CANCELLED
 * @param refunded         CONFIRMED reservations whose payment was refunded
 * @param skippedExpired   EXPIRED bookings booking-service left untouched
 * @param alreadyCancelled bookings that were CANCELLED before this call, so no money moved (req 5.5)
 * @param complete         {@code false} when at least one booking could not be processed; event-service
 *                         keeps the cancellation pending and retries on the next call (N3)
 */
public record EventCancellationSummary(long eventId,
                                       int cancelledPending,
                                       int refunded,
                                       int skippedExpired,
                                       int alreadyCancelled,
                                       boolean complete) {
}
