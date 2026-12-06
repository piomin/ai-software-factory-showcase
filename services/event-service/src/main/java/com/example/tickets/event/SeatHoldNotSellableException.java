package com.example.tickets.event;

/**
 * The seats of a hold are not all HELD anymore - already sold, already released, or taken by
 * someone else - so the hold can never be sold. Mapped to HTTP 409.
 */
public class SeatHoldNotSellableException extends RuntimeException {

    public SeatHoldNotSellableException(String holdId, long seats, long sellable) {
        super("Seat hold " + holdId + " cannot be sold: its seats are not all HELD ("
                + seats + " seats carry the hold, " + sellable + " of them are HELD)");
    }
}
