package com.example.tickets.event;

/**
 * Raised when a reservation is attempted for an event that is not on sale: DRAFT, CANCELLED or one
 * that has already started. Kept apart from {@link NotEnoughTicketsException} on purpose - that one
 * means "sold out" and is the only case booking-service maps onto its own 409, so this rejection
 * travels with a different status code (see {@link EventExceptionHandler}).
 */
public class EventNotReservableException extends RuntimeException {

    public EventNotReservableException(long id) {
        super("Event " + id + " is not reservable; only published events that have not started can be reserved");
    }
}
