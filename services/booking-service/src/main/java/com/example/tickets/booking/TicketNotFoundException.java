package com.example.tickets.booking;

/**
 * No ticket of the addressed event answers to the submitted code (#248, req 5.5). An unknown code,
 * a code of another event and a code whose event the caller cannot even address all collapse into
 * this one exception with this one fixed message, so a scanning organizer cannot tell a mistyped
 * code from one belonging to somebody else's event - and the code itself is never echoed back.
 */
public class TicketNotFoundException extends RuntimeException {

    public static final String MESSAGE = "ticket not found for this event";

    public TicketNotFoundException() {
        super(MESSAGE);
    }
}
