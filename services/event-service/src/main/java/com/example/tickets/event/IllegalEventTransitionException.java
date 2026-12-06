package com.example.tickets.event;

/**
 * A lifecycle action the status of an event does not allow - publishing an already published event,
 * cancelling a draft, editing a finished event, deleting a published one. Answered 409 with RFC 9457
 * Problem Details that name the status the event is in and the status the caller asked for, so a
 * client can tell {@code PUBLISHED -> PUBLISHED} from {@code CANCELLED -> PUBLISHED} without parsing
 * the message (issue #163, req 3.3-3.6).
 */
public class IllegalEventTransitionException extends RuntimeException {

    private final EventStatus currentStatus;

    /**
     * The status the transition would have produced. {@code null} for actions without a target
     * status, i.e. deleting an event, where there is nothing left to name.
     */
    private final EventStatus requestedStatus;

    IllegalEventTransitionException(EventStatus currentStatus, EventStatus requestedStatus, String message) {
        super(message);
        this.currentStatus = currentStatus;
        this.requestedStatus = requestedStatus;
    }

    public EventStatus getCurrentStatus() {
        return currentStatus;
    }

    public EventStatus getRequestedStatus() {
        return requestedStatus;
    }
}
