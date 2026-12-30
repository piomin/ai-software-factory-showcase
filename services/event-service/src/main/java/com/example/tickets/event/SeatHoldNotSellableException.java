package com.example.tickets.event;

/**
 * A hold can never be sold: either its seats are not all HELD anymore - already sold, already
 * released, or taken by someone else - or the event behind it is off sale, so a {@code CANCELLED} or
 * finished event leaves no active hold sellable (issue #226, req 1.3). Mapped to HTTP 409.
 */
public class SeatHoldNotSellableException extends RuntimeException {

    public SeatHoldNotSellableException(String holdId, long seats, long sellable) {
        super("Seat hold " + holdId + " cannot be sold: its seats are not all HELD ("
                + seats + " seats carry the hold, " + sellable + " of them are HELD)");
    }

    public SeatHoldNotSellableException(String detail) {
        super(detail);
    }
}
