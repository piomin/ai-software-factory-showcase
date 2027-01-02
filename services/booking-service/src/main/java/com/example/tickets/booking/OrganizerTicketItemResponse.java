package com.example.tickets.booking;

import java.time.LocalDateTime;

/**
 * One row of the organizer ticket list (#251, req 5.6): what the door staff needs to see per
 * guest - name, seat (null for count-based reservations), status and the UTC check-in time when
 * there is one. The ticket code is deliberately absent from this DTO entirely (N5): the organizer
 * list is a roster, not a door credential, and a leaked list must not hand out scannable codes.
 *
 * @param guestName   holder's display name captured at issuance
 * @param seat        seat label, e.g. {@code Parterre A 1}, or null
 * @param status      current ticket status, VOID rows included and recognizable as such
 * @param checkedInAt check-in time in UTC, null while the ticket was never scanned
 */
public record OrganizerTicketItemResponse(String guestName, String seat, TicketStatus status,
                                          LocalDateTime checkedInAt) {

    static OrganizerTicketItemResponse of(Ticket ticket) {
        return new OrganizerTicketItemResponse(ticket.getGuestName(), ticket.getSeatLabel(),
                ticket.getStatus(), ticket.getCheckedInAt());
    }
}
