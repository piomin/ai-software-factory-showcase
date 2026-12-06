package com.example.tickets.event;

/**
 * Identity of the caller as forwarded by the gateway in the {@code X-User-Id} and
 * {@code X-User-Role} headers (issue #149, req 1.3/1.4). The values are never read from the
 * request body and never resolved with a per-request call to account-service (N5) - the gateway
 * verified the login token and dropped any client-supplied identity headers before adding these
 * (issue #143), so inside event-service they are the only trusted source of the caller.
 *
 * @param userId id of the caller, never {@code null}
 * @param role   role claim forwarded by the gateway, never {@code null} for organizer endpoints
 */
public record AuthenticatedPrincipal(Long userId, String role) {

    public boolean hasRole(String expected) {
        return role != null && role.equalsIgnoreCase(expected);
    }
}
