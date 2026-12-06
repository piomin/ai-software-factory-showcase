package com.example.tickets.event;

/**
 * The request reached event-service without a usable identity forwarded by the gateway, so there
 * is no verifiable caller - answered 401 with RFC 9457 Problem Details, like the gateway itself
 * does for anonymous traffic (issue #149, req 2.1).
 */
public class UnauthorizedException extends RuntimeException {

    public UnauthorizedException(String message) {
        super(message);
    }
}
