package com.example.tickets.event;

/**
 * A business rule of an event request that Bean Validation cannot express - the offending field is
 * carried so the exception handler can report it like a constraint violation does
 * (issue #149, req 3.2).
 */
public class EventValidationException extends RuntimeException {

    private final String field;

    public EventValidationException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String getField() {
        return field;
    }
}
