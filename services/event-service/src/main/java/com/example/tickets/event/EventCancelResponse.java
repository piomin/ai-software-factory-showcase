package com.example.tickets.event;

/**
 * What a cancel request did (issue #174, req 5.1-5.5). The status and the stored reason are echoed back
 * so the organizer sees the same values the management read shows afterwards; {@code refundsPending} is
 * the part the owner has to act on: {@code true} - answered 202 - means the event is cancelled and
 * nobody can book it any more, but booking-service has not finished refunding the reservations yet, so
 * the owner tells the customers refunds are still in progress and simply calls again later. The
 * management view keeps exposing the underlying {@code cancellationPending} flag instead.
 */
public record EventCancelResponse(String status, String cancelReason, boolean refundsPending) {

    static EventCancelResponse of(Event event, boolean refundsPending) {
        return new EventCancelResponse(
                event.getStatus() == null ? null : event.getStatus().name(),
                event.getCancelReason(),
                refundsPending);
    }
}
