package com.example.tickets.event;

/**
 * booking-service could not be asked to cancel and refund the reservations of an event - it answered
 * 5xx, answered 2xx without a usable summary, or was not reachable at all (issue #174, req 3.5/5.5).
 * This is deliberately not mapped to an HTTP status: the caller still sees its cancellation accepted
 * (202), because the event itself was cancelled and only the refunds are outstanding. The cancel
 * endpoint retries the sweep on the next call, and booking-service's sweep is idempotent, so nothing
 * is refunded twice.
 */
public class BookingServiceUnavailableException extends RuntimeException {

    BookingServiceUnavailableException(String message) {
        super(message);
    }

    BookingServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
