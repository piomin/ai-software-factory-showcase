package com.example.tickets.booking;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * event-service answered a seat-level release or sell with 404: it never issued a hold with this
 * reference for that booking's event (#156). Either the hold was never taken or event-service has
 * already forgotten it - in both cases the seats are not held for this booking anymore.
 */
public class SeatHoldNotFoundException extends ResponseStatusException {

    public SeatHoldNotFoundException(String holdId) {
        super(HttpStatus.NOT_FOUND, "Seat hold not found for id: " + holdId);
    }
}
