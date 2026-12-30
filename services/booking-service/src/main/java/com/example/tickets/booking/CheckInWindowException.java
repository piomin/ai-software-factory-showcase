package com.example.tickets.booking;

/**
 * The scan arrived outside the configurable check-in window (#248, req 5.2, assumption 4). Mapped
 * to 409; the message says which side of the window the call fell on, never a ticket detail.
 */
public class CheckInWindowException extends RuntimeException {

    public CheckInWindowException(String message) {
        super(message);
    }
}
