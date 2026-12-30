package com.example.tickets.booking;

import java.time.LocalDateTime;

/**
 * Answer of a successful check-in (#248, req 5.3): who the ticket admits and where they sit, so the
 * door staff can greet them; {@code seat} is null for count-based reservations (assumption 5).
 * {@code checkedInAt} is the stored check-in time in UTC. The ticket code is deliberately not
 * repeated back - the caller already holds it.
 *
 * @param guestName   holder's display name captured at issuance
 * @param seat        seat label, e.g. {@code Parterre A 1}, or null
 * @param checkedInAt check-in time in UTC
 */
public record CheckInResponse(String guestName, String seat, LocalDateTime checkedInAt) {

    static CheckInResponse of(Ticket ticket) {
        return new CheckInResponse(ticket.getGuestName(), ticket.getSeatLabel(), ticket.getCheckedInAt());
    }
}
