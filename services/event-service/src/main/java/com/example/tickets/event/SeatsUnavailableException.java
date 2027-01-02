package com.example.tickets.event;

import java.util.List;

/**
 * A seat hold could not be taken because at least one requested seat is not FREE; the whole hold
 * is rolled back and the offending seats are reported with their current status. Mapped to HTTP
 * 409 with the seats added to the problem details as {@code unavailableSeats}.
 */
public class SeatsUnavailableException extends RuntimeException {

    private final List<UnavailableSeat> unavailableSeats;

    public SeatsUnavailableException(List<UnavailableSeat> unavailableSeats) {
        super(describe(unavailableSeats));
        this.unavailableSeats = List.copyOf(unavailableSeats);
    }

    private static String describe(List<UnavailableSeat> unavailableSeats) {
        if (unavailableSeats.isEmpty()) {
            return "Requested seats could not be held because they are no longer free";
        }
        return "Seats are not available: " + String.join(", ", unavailableSeats.stream()
                .map(seat -> "seat " + seat.id() + " is " + seat.status())
                .toList());
    }

    public List<UnavailableSeat> getUnavailableSeats() {
        return unavailableSeats;
    }
}
