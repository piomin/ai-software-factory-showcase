package com.example.tickets.booking;

import java.time.LocalDateTime;

/**
 * The ticket was already checked in (#248, req 5.4) - a second submit is refused with the time of
 * the <em>first</em> check-in so the organizer can tell the holder when they arrived. Mapped to 409;
 * distinct from {@link TicketUsedException} of issue #231, whose fixed detail belongs to the
 * cancel flow. The stored {@code checkedInAt} is UTC.
 */
public class TicketAlreadyCheckedInException extends RuntimeException {

    private final LocalDateTime checkedInAt;

    public TicketAlreadyCheckedInException(LocalDateTime checkedInAt) {
        super("ticket was already checked in at " + checkedInAt + " UTC");
        this.checkedInAt = checkedInAt;
    }

    public LocalDateTime getCheckedInAt() {
        return checkedInAt;
    }
}
