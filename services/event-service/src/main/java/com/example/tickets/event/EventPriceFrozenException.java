package com.example.tickets.event;

/**
 * An edit of an already {@link EventStatus#PUBLISHED} event that tries to change the ticket price
 * after tickets were reserved for it (issue #172, req 4.6). Once a single ticket is sold the price
 * the customers booked at becomes binding, so any value that differs from the stored one is refused
 * - the unchanged price is still accepted. Answered 409 with RFC 9457 Problem Details whose
 * {@code detail} states that the price is frozen once tickets are reserved. A message is carried
 * rather than the two prices so the handler stays free of formatting rules.
 */
public class EventPriceFrozenException extends RuntimeException {

    EventPriceFrozenException(String message) {
        super(message);
    }
}
