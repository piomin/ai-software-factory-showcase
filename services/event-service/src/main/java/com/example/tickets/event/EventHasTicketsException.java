package com.example.tickets.event;

/**
 * A delete refused because the draft already handed tickets to customers or has an open seat hold,
 * so removing its row would strand reservations nobody can honour any more. Answered 409 with RFC
 * 9457 Problem Details whose {@code detail} names the taken tickets and tells the organizer to
 * cancel the event instead of deleting it (issue #168, req 4.7). A message is carried rather than a
 * count because the same rejection covers both the sold-ticket and the open-hold case.
 */
public class EventHasTicketsException extends RuntimeException {

    EventHasTicketsException(String message) {
        super(message);
    }
}
