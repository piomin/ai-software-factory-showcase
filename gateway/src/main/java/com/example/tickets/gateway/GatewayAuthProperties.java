package com.example.tickets.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Gateway authentication configuration (issue #118): the request patterns the gateway forwards
 * without a bearer token. Each entry is either {@code "METHOD /pattern"} (e.g.
 * {@code "POST /api/auth/login"}) or a bare {@code "/pattern"} that matches any method; patterns
 * use Spring's {@code PathPattern} syntax. Everything else - bookings, payments, the event writes,
 * the organizer paths and the authenticated account endpoints - requires a valid, unexpired login
 * token.
 *
 * <p>The defaults mirror {@code gateway.auth.public-paths} in {@code application.yml} so the list
 * is bound, overridable and testable instead of being hardcoded in the filter.
 */
@ConfigurationProperties(prefix = "gateway.auth")
public record GatewayAuthProperties(List<String> publicPaths) {

    public static final List<String> DEFAULT_PUBLIC_PATHS = List.of(
            "GET /api/events",
            "GET /api/events/{id:[0-9]+}",
            "GET /api/events/{id:[0-9]+}/seats",
            "/api/auth/**",
            "POST /api/accounts/register",
            "POST /api/accounts/login",
            "/actuator/**");

    public GatewayAuthProperties {
        publicPaths = (publicPaths == null || publicPaths.isEmpty())
                ? DEFAULT_PUBLIC_PATHS
                : List.copyOf(publicPaths);
    }
}
