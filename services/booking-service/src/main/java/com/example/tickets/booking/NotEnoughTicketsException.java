package com.example.tickets.booking;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.server.ResponseStatusException;

public class NotEnoughTicketsException extends ResponseStatusException {

    public NotEnoughTicketsException(int tickets) {
        super(HttpStatus.CONFLICT, "Not enough tickets available");
    }

    /**
     * The seat-level counterpart (issue #150): event-service answered a seat hold with 409 because
     * at least one of the requested seats is not free anymore.
     */
    public NotEnoughTicketsException(String reason) {
        super(HttpStatus.CONFLICT, reason);
    }
}
