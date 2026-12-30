package com.example.tickets.booking;

/**
 * Raised when an endpoint requires a CONFIRMED reservation - like the customer ticket list, which
 * only exists once payment went through (#237, req 4.4) - and the caller's booking sits in another
 * status (PENDING_PAYMENT, CANCELLED, EXPIRED). Mapped to HTTP 409 with the message as the
 * RFC 9457 detail. Ownership is checked before this ever runs, so it cannot leak a foreign booking's
 * status.
 */
public class BookingNotConfirmedException extends RuntimeException {

    public BookingNotConfirmedException(String message) {
        super(message);
    }
}
