package com.example.tickets.booking;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * A seat hold was refused because at least one requested seat is not free anymore (#156):
 * event-service answered the hold with 409 and named the offending seats in the
 * {@code unavailableSeats} property of its Problem Details. The seats are carried along so the
 * booking API can report them to the caller (req 4.2, 6.4); an empty list means event-service
 * answered 409 without naming them, e.g. an older version of that service.
 */
public class SeatsUnavailableException extends ResponseStatusException {

    private final List<UnavailableSeat> unavailableSeats;

    public SeatsUnavailableException(List<UnavailableSeat> unavailableSeats) {
        super(HttpStatus.CONFLICT, describe(unavailableSeats));
        this.unavailableSeats = List.copyOf(unavailableSeats);
    }

    private static String describe(List<UnavailableSeat> unavailableSeats) {
        if (unavailableSeats.isEmpty()) {
            return "Requested seats are no longer available";
        }
        return "Seats are not available: " + String.join(", ",
                unavailableSeats.stream().map(UnavailableSeat::describe).toList());
    }

    public List<UnavailableSeat> getUnavailableSeats() {
        return unavailableSeats;
    }
}
