package com.example.tickets.booking;

/**
 * The ticket was voided when its booking or the whole event was cancelled (#248, req 5.4, #231) -
 * it can never be checked in again. Mapped to 409 with its own message, deliberately different from
 * the already-checked-in answer so the organizer sees why the guest is turned away.
 */
public class TicketVoidedException extends RuntimeException {

    public TicketVoidedException() {
        super("ticket has been voided and can no longer be checked in");
    }
}
