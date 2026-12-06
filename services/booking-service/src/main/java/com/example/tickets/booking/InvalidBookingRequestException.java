package com.example.tickets.booking;

/**
 * A create-booking request that is syntactically valid but cannot be honoured: it asks for seats
 * and a ticket count at the same time, or for neither (req 4.4, assumption 5). Mapped to HTTP 400
 * with the message as the RFC 9457 detail.
 */
public class InvalidBookingRequestException extends RuntimeException {

    public InvalidBookingRequestException(String message) {
        super(message);
    }
}
