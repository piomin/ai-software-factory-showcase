package com.example.tickets.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Gateway authentication configuration (issue #118, extended by issue #248): the request patterns
 * the gateway forwards without a bearer token, and the request patterns that additionally require
 * the ORGANIZER role claim. Each entry is either {@code "METHOD /pattern"} (e.g.
 * {@code "POST /api/auth/login"}) or a bare {@code "/pattern"} that matches any method; patterns
 * use Spring's {@code PathPattern} syntax. Everything not public - bookings, payments, the event
 * writes, the organizer paths and the authenticated account endpoints - requires a valid,
 * unexpired login token.
 *
 * <p>The defaults mirror {@code gateway.auth.public-paths} and {@code gateway.auth.organizer-paths}
 * in {@code application.yml} so both lists are bound, overridable and testable instead of being
 * hardcoded in the filter.
 */
@ConfigurationProperties(prefix = "gateway.auth")
public record GatewayAuthProperties(List<String> publicPaths, List<String> organizerPaths) {

    public static final List<String> DEFAULT_PUBLIC_PATHS = List.of(
            "GET /api/events",
            "GET /api/events/{id:[0-9]+}",
            "GET /api/events/{id:[0-9]+}/seats",
            "/api/auth/**",
            "POST /api/accounts/register",
            "POST /api/accounts/login",
            "/actuator/**");

    /**
     * Door endpoints of issue #248: authenticated but ORGANIZER-only. The gateway refuses a
     * non-organizer token with 403 there instead of forwarding it; the service still re-checks the
     * forwarded role, so a request that somehow bypasses the gateway gains nothing.
     */
    public static final List<String> DEFAULT_ORGANIZER_PATHS = List.of(
            "POST /api/events/{eventId}/check-in",
            "GET /api/events/{eventId}/tickets");

    public GatewayAuthProperties {
        publicPaths = (publicPaths == null || publicPaths.isEmpty())
                ? DEFAULT_PUBLIC_PATHS
                : List.copyOf(publicPaths);
        organizerPaths = (organizerPaths == null || organizerPaths.isEmpty())
                ? DEFAULT_ORGANIZER_PATHS
                : List.copyOf(organizerPaths);
    }
}
