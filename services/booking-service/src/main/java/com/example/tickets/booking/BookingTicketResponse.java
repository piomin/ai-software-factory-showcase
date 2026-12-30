package com.example.tickets.booking;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One ticket of the owning customer's confirmed reservation (#237, req 4.1, assumption 6): the
 * ticket code, its lifecycle status and the nullable seat label, together with the <em>current</em>
 * event data read live from event-service - not the snapshot taken when the booking was made. The
 * code is a secret: it is revealed here because the owner may see it (req 4.1) but it must never
 * reach a log line (N5).
 *
 * @param seat the seat label ("sector row number") or {@code null} for a count-based reservation
 *             (assumption 5)
 */
public record BookingTicketResponse(String code,
                                    TicketStatus status,
                                    String seat,
                                    TicketEventResponse event) {

    /**
     * The event data attached to every ticket of the list. {@code date} and {@code startsAt} can be
     * null when event-service runs without them; {@code startsAt} is local wall time, {@code date}
     * its day.
     */
    public record TicketEventResponse(long id,
                                      String name,
                                      String venue,
                                      String city,
                                      LocalDate date,
                                      LocalDateTime startsAt) {

        static TicketEventResponse from(EventDetails event) {
            return new TicketEventResponse(event.id(), event.name(), event.venue(), event.city(),
                    event.date(), event.startsAt());
        }
    }
}
