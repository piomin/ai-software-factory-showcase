package com.example.tickets.booking;

/**
 * Check-in was addressed at an event that is not PUBLISHED (#248, req 5.1) - drafts and cancelled
 * events have no audience to let in. Mapped to 409; the answer says nothing about any ticket, so a
 * non-published event cannot be probed for one.
 */
public class EventNotPublishedException extends RuntimeException {

    public EventNotPublishedException() {
        super("check-in is only available for a published event");
    }
}
