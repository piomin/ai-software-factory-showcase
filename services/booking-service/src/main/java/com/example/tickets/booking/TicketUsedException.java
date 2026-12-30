package com.example.tickets.booking;

/**
 * Raised when a CONFIRMED booking cannot be cancelled because one of its tickets has already been
 * checked in (req 3.2, issue #231). Mapped to HTTP 409 with the given message as the RFC 9457
 * detail; nothing is refunded and no ticket is voided when it is thrown.
 */
public class TicketUsedException extends RuntimeException {

    public TicketUsedException(String message) {
        super(message);
    }
}
