package com.example.tickets.booking;

/**
 * The request reached booking-service without a usable identity forwarded by the gateway, so there
 * is no verifiable caller - answered 401 with RFC 9457 Problem Details, like the gateway itself
 * does for anonymous traffic (#248, req 2.1 - copied from event-service, issue #149).
 */
public class UnauthorizedException extends RuntimeException {

    public UnauthorizedException(String message) {
        super(message);
    }
}
