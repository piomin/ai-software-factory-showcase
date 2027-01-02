package com.example.tickets.booking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Cancels and refunds every reservation of one event when event-service finishes it
 * (req 5.2-5.5, N2). Internal service-to-service work: no end-user token is involved and no
 * identity header is trusted; what a booking holds goes back through {@link SeatHoldCoordinator} -
 * the seat hold of a seat reservation, the ticket counter of a legacy one - so this service never
 * reads event-service tables.
 *
 * <p>Each booking is processed by {@link BookingService#cancelForEventSweep(long)} in its own
 * transaction, so a single failure (typically a release the event service cannot answer)
 * neither rolls back the bookings already handled nor stops the sweep: the response is
 * {@code complete = false} and event-service records "refunds in progress" and retries (N3). The
 * sweep is idempotent, so a retry only does the work that is still outstanding (req 5.5).
 *
 * <p>Concurrency (N4): event-service refuses new reservations for a non-published event, but a
 * booking created just before the event was unpublished could still be pending or confirmed when
 * this sweep reads the booking list. The status of every booking is therefore re-read after it was
 * handled, and the whole event is queried again at the end; anything still active is logged and
 * reported through {@code complete = false} so the caller retries and picks the booking up.
 *
 * <p>Known limitation shared with the user-facing cancel and the expiry job: a reservation is
 * released before its transaction commits, so a commit that fails right after a successful release
 * leaves the booking active and a retry releases a second time. For a seat hold that retry is
 * harmless - event-service frees the seats of a hold that is already released without changing a
 * row (#156) - it only remains a risk for the ticket counter of a legacy booking. Refunds cannot
 * duplicate because the payment row decides them.
 */
@Service
class EventCancellationService {

    private static final Logger log = LoggerFactory.getLogger(EventCancellationService.class);

    private final BookingRepository bookingRepository;
    private final BookingService bookingService;

    EventCancellationService(BookingRepository bookingRepository, BookingService bookingService) {
        this.bookingRepository = bookingRepository;
        this.bookingService = bookingService;
    }

    EventCancellationSummary cancelEvent(long eventId) {
        List<Booking> bookings = bookingRepository.findByEventId(eventId);
        log.info("Cancellation sweep for event={} found {} reservation(s)", eventId, bookings.size());

        int cancelledPending = 0;
        int refunded = 0;
        int skippedExpired = 0;
        int alreadyCancelled = 0;
        boolean complete = true;

        for (Booking booking : bookings) {
            long bookingId = booking.getId();
            try {
                BookingService.EventSweepOutcome outcome = bookingService.cancelForEventSweep(bookingId);
                switch (outcome) {
                    case CANCELLED_PENDING -> cancelledPending++;
                    case REFUNDED_AND_CANCELLED -> refunded++;
                    // Cancelled without a refund, so it belongs to no counter (assumption 3).
                    case CANCELLED_LEGACY -> log.info("Event={} booking={} cancelled without refund", eventId, bookingId);
                    case SKIPPED_EXPIRED -> skippedExpired++;
                    case ALREADY_CANCELLED -> alreadyCancelled++;
                    case SKIPPED_ALREADY_REFUNDED -> complete = false;
                }
            } catch (RuntimeException e) {
                log.warn("Could not cancel booking {} of event {}; leaving it for the next sweep",
                        bookingId, eventId, e);
                complete = false;
            }
            if (isActive(bookingId)) {
                log.warn("Booking {} of event {} is still active after the sweep; event-service should retry",
                        bookingId, eventId);
                complete = false;
            }
        }

        List<Booking> stillActive = bookingRepository.findByEventId(eventId).stream()
                .filter(this::isActive)
                .toList();
        if (!stillActive.isEmpty()) {
            log.warn("Event {} still has {} active reservation(s) after the sweep: {}; event-service should retry",
                    eventId, stillActive.size(), stillActive.stream().map(Booking::getId).toList());
            complete = false;
        }

        log.info("Cancellation sweep for event={}: pending={} refunded={} skippedExpired={} "
                        + "alreadyCancelled={} complete={}",
                eventId, cancelledPending, refunded, skippedExpired, alreadyCancelled, complete);
        return new EventCancellationSummary(eventId, cancelledPending, refunded, skippedExpired,
                alreadyCancelled, complete);
    }

    /**
     * Re-reads the status through a scalar query instead of {@code findById}, so the answer comes
     * from the database and not from a persistence-context copy loaded before the nested transaction
     * of the sweep committed. Nothing is locked here: the sweep does not act on the result beyond
     * reporting {@code complete = false}, and the next sweep cancels the booking for good.
     */
    private boolean isActive(long bookingId) {
        return bookingRepository.findStatusById(bookingId)
                .map(EventCancellationService::isActiveStatus)
                .orElse(false);
    }

    private boolean isActive(Booking booking) {
        return isActiveStatus(booking.getStatus());
    }

    /** A booking that still holds tickets and can still be paid or cancelled. */
    private static boolean isActiveStatus(Booking.Status status) {
        return status == Booking.Status.PENDING_PAYMENT || status == Booking.Status.CONFIRMED;
    }
}
