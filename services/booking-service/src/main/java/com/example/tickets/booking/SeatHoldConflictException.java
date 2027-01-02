package com.example.tickets.booking;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * event-service refused to sell or release a seat hold with 409 (#156) - typically because the
 * seats of the hold are not HELD anymore, so they were already sold, already released or taken by
 * somebody else. Reported to the caller as a conflict: the booking and the hold exist, only the
 * requested state change cannot be applied.
 */
public class SeatHoldConflictException extends ResponseStatusException {

    public SeatHoldConflictException(String holdId, String reason) {
        super(HttpStatus.CONFLICT, "Seat hold " + holdId + " cannot be applied: " + reason);
    }
}
