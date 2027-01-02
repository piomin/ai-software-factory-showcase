package com.example.tickets.booking;

/**
 * A requested seat event-service refused to hold, exactly as its 409 Problem Details reports it in
 * the {@code unavailableSeats} property (#156). The booking API replays the list untouched so the
 * caller can name the seats that are gone instead of only learning that the booking failed
 * (req 4.2, 6.4). {@code status} is the seat's current state as a plain string so a status this
 * service does not know about still deserializes.
 */
public record UnavailableSeat(Long id,
                              String sectorName,
                              String row,
                              Integer number,
                              String status) {

    /** Human-readable form of one seat, used in the detail of a rejected hold. */
    String describe() {
        return "seat " + id + " (" + sectorName + " " + row + number + ") is " + status;
    }
}
