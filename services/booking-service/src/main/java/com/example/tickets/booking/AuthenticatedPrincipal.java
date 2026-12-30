package com.example.tickets.booking;

/**
 * Identity of the caller as forwarded by the gateway in the {@code X-User-Id} and
 * {@code X-User-Role} headers (#248, req 1.3/1.4 - the event-service pattern of issue #149 copied
 * into booking-service). The values are never read from the request body and never resolved with a
 * per-request call to account-service (N5) - the gateway verified the login token and dropped any
 * client-supplied identity headers before adding these (issue #143), so inside booking-service they
 * are the only trusted source of the caller.
 *
 * @param userId id of the caller, never {@code null}
 * @param role   role claim forwarded by the gateway, never {@code null} for organizer endpoints
 */
public record AuthenticatedPrincipal(Long userId, String role) {

    public boolean hasRole(String expected) {
        return role != null && role.equalsIgnoreCase(expected);
    }
}
