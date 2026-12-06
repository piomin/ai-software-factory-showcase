package com.example.tickets.event;

/**
 * A seat hold request names seat ids that can never be held as a set - the same id twice, an id
 * that does not exist, or an id of another event. Mapped to HTTP 400, unlike a seat that exists
 * and merely is not FREE right now, which is a 409.
 */
public class InvalidSeatHoldRequestException extends RuntimeException {

    public InvalidSeatHoldRequestException(String message) {
        super(message);
    }
}
