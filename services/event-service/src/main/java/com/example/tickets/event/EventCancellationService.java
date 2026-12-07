package com.example.tickets.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Drives the cancellation of an event for its organizer (issue #174, req 5.1-5.5, N2/N3): the event is
 * cancelled here first and booking-service is only then asked to cancel and refund every reservation of
 * it - event-service never touches a booking table, it names the event and trusts the sweep over that
 * endpoint (#122).
 *
 * <p>The order of the two steps is the whole point. {@link EventService#markCancelled} commits
 * {@code CANCELLED} plus {@code cancellationPending = true} on its own, so from that moment the event is
 * out of the catalogue and nobody can book it again, whatever happens next (req 3.5). The HTTP call
 * therefore never runs inside a transaction that could still roll that write back.
 *
 * <p>What the sweep answers decides the answer to the organizer: a complete sweep clears the flag and
 * the owner gets 200 with {@code refundsPending = false}; an unreachable booking-service or an
 * incomplete sweep keeps the event cancelled with the flag set, logs a warning and answers 202 with
 * {@code refundsPending = true} - "refunds still in progress" (req 5.5). A repeat of the same request
 * runs the sweep again until it completes, and the sweep is idempotent on the booking side, so no
 * reservation is ever refunded twice (N3). An event that is already cancelled with nothing pending
 * needs no call at all, which is also what makes a repeat after a successful cancellation cheap.
 */
@Service
class EventCancellationService {

    private static final Logger log = LoggerFactory.getLogger(EventCancellationService.class);

    private final EventService eventService;
    private final EventCancellationClient bookingClient;

    EventCancellationService(EventService eventService, EventCancellationClient bookingClient) {
        this.eventService = eventService;
        this.bookingClient = bookingClient;
    }

    /**
     * Cancels the caller's own event {@code id} with {@code reason} and reports whether the refunds are
     * done. The 404 of an event the caller does not own and the 409 of a status that cannot be cancelled
     * come from {@link EventService}, before anything is written.
     */
    EventCancelResponse cancel(AuthenticatedPrincipal principal, long id, String reason) {
        EventService.CancellationStage stage = eventService.markCancelled(principal, id, reason);
        if (!stage.bookingCallRequired()) {
            log.info("Event {} was cancelled earlier with nothing outstanding; no booking service call needed", id);
            return EventCancelResponse.of(stage.event(), false);
        }
        boolean refundsSettled = sweepReservationsOf(id);
        eventService.settleCancellation(id, !refundsSettled);
        return EventCancelResponse.of(stage.event(), !refundsSettled);
    }

    /**
     * Asks booking-service for the cancellation sweep of one event. {@code true} only when it says the
     * sweep is complete; every other outcome - an incomplete sweep, an unreachable or failing service -
     * is logged and left for the next call.
     */
    private boolean sweepReservationsOf(long eventId) {
        try {
            EventCancellationSummary summary = bookingClient.cancelEvent(eventId);
            if (summary.complete()) {
                log.info("Booking service cancelled every reservation of event {} (pending={} refunded={} "
                                + "skippedExpired={} alreadyCancelled={})",
                        eventId, summary.cancelledPending(), summary.refunded(),
                        summary.skippedExpired(), summary.alreadyCancelled());
                return true;
            }
            log.warn("Booking service could not finish cancelling the reservations of event {} "
                            + "(refunded={} alreadyCancelled={}); refunds stay pending and the next call retries",
                    eventId, summary.refunded(), summary.alreadyCancelled());
            return false;
        } catch (BookingServiceUnavailableException e) {
            log.warn("Booking service could not cancel the reservations of event {}; refunds stay pending: {}",
                    eventId, e.toString());
            return false;
        }
    }
}
