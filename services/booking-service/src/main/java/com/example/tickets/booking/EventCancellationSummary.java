package com.example.tickets.booking;

/**
 * Result of the internal cancellation sweep of one event (req 5.2-5.5).
 *
 * @param eventId         the event whose reservations were swept
 * @param cancelledPending PENDING_PAYMENT reservations released and moved to CANCELLED
 * @param refunded        CONFIRMED reservations whose SUCCESS payment was flipped to REFUNDED;
 *                        legacy confirmed bookings without a payment row are cancelled but not
 *                        counted here (assumption 3)
 * @param skippedExpired  EXPIRED bookings left untouched - their tickets were already returned by
 *                        the expiry job (req 5.1)
 * @param alreadyCancelled bookings that were CANCELLED before this call, so no money moved (req 5.5)
 * @param complete        {@code false} when at least one booking could not be processed - the caller
 *                        is expected to retry this call until it turns {@code true} (N3)
 */
public record EventCancellationSummary(long eventId,
                                       int cancelledPending,
                                       int refunded,
                                       int skippedExpired,
                                       int alreadyCancelled,
                                       boolean complete) {
}
