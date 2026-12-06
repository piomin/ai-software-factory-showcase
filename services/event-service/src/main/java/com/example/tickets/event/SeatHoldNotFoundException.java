package com.example.tickets.event;

/**
 * No seat hold with this reference exists for the requested event. Mapped to HTTP 404.
 */
public class SeatHoldNotFoundException extends RuntimeException {

    public SeatHoldNotFoundException(String holdId) {
        super("Seat hold not found for id: " + holdId);
    }
}
