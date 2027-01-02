package com.example.tickets.event;

/**
 * The caller is authenticated but its forwarded role is not the one the endpoint requires -
 * answered 403 with RFC 9457 Problem Details (issue #149, req 2.2).
 */
public class ForbiddenException extends RuntimeException {

    private final String requiredRole;

    public ForbiddenException(String requiredRole, String message) {
        super(message);
        this.requiredRole = requiredRole;
    }

    public String getRequiredRole() {
        return requiredRole;
    }
}
