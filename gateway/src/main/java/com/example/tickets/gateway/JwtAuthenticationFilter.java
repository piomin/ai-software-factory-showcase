package com.example.tickets.gateway;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Verifies the login JWT of every non-public request at the gateway (issue #118, requirements
 * 3.1-3.4) and forwards the caller's identity to the routed service in {@code X-Customer-Id},
 * {@code X-Customer-Email}, {@code X-Customer-Name} and, as of issue #143 (requirements 1.2 and
 * 1.4), {@code X-User-Id} and {@code X-User-Role}.
 *
 * <p>Tokens are the ones account-service issues on login (issue #113), so verification is
 * signature + {@code exp} only with the shared HMAC key and never a call to account-service per
 * request (N5); a missing, malformed, expired or foreign-signed token is answered with 401
 * (RFC 9457) straight from the gateway and the request is never forwarded. Client-supplied identity
 * headers are always dropped first, so the identity cannot be spoofed (also on public routes, where
 * no identity is forwarded at all). The role is taken from the token's {@code role} claim and
 * forwarded only when present; deciding what a role may do stays inside the owning service - with
 * one exception added by issue #248: the configured {@link GatewayAuthProperties#organizerPaths()}
 * (the ticket check-in door endpoint) are answered with 403 at the gateway when the verified token
 * carries no ORGANIZER role, so door traffic from an ordinary customer never even reaches a
 * service. No service database is touched (N3) and no state is kept in the gateway (N4).
 */
class JwtAuthenticationFilter implements GlobalFilter, Ordered {

    static final String CUSTOMER_ID_HEADER = "X-Customer-Id";
    static final String CUSTOMER_EMAIL_HEADER = "X-Customer-Email";
    static final String CUSTOMER_NAME_HEADER = "X-Customer-Name";
    static final String USER_ID_HEADER = "X-User-Id";
    static final String USER_ROLE_HEADER = "X-User-Role";

    private static final List<String> IDENTITY_HEADERS = List.of(
            CUSTOMER_ID_HEADER, CUSTOMER_EMAIL_HEADER, CUSTOMER_NAME_HEADER, USER_ID_HEADER, USER_ROLE_HEADER);
    private static final String ROLE_CLAIM = "role";
    private static final String ORGANIZER_ROLE = "ORGANIZER";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);
    private static final PathPatternParser PATTERN_PARSER = new PathPatternParser();

    private final SecretKey key;
    private final List<MethodPath> publicPaths;
    private final List<MethodPath> organizerPaths;

    JwtAuthenticationFilter(String secret, GatewayAuthProperties properties) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "account.jwt.secret must be configured (set ACCOUNT_JWT_SECRET); refusing to start");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.publicPaths = properties.publicPaths().stream().map(MethodPath::parse).toList();
        this.organizerPaths = properties.organizerPaths().stream().map(MethodPath::parse).toList();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        if (isPublic(request)) {
            return chain.filter(withoutIdentityHeaders(exchange));
        }
        String authorization = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return unauthorized(exchange, "A bearer token is required");
        }
        Claims claims;
        try {
            claims = Jwts.parser().verifyWith(key).build()
                    .parseSignedClaims(authorization.substring(BEARER_PREFIX.length()).trim())
                    .getPayload();
        } catch (JwtException | IllegalArgumentException e) {
            // The exception message can quote parts of the token, so only its type is logged.
            log.debug("Rejected token for {} {}: {}", request.getMethod(), request.getPath(),
                    e.getClass().getSimpleName());
            return unauthorized(exchange, "The token is invalid or expired");
        }
        if (claims.getSubject() == null || claims.getSubject().isBlank()) {
            log.debug("Rejected token without a subject for {} {}", request.getMethod(), request.getPath());
            return unauthorized(exchange, "The token has no subject");
        }
        // #248: the door endpoint is ORGANIZER-only already at the gateway; only the claim type is
        // logged, never its value.
        if (matches(organizerPaths, request)) {
            String role = claims.get(ROLE_CLAIM, String.class);
            if (role == null || !role.trim().equalsIgnoreCase(ORGANIZER_ROLE)) {
                log.debug("Refused organizer path {} {} for a token without the organizer role",
                        request.getMethod(), request.getPath());
                return forbidden(exchange);
            }
        }
        return chain.filter(forwardIdentity(exchange, claims));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 100;
    }

    private boolean isPublic(ServerHttpRequest request) {
        return matches(publicPaths, request);
    }

    private static boolean matches(List<MethodPath> paths, ServerHttpRequest request) {
        return paths.stream().anyMatch(path -> path.matches(request));
    }

    private ServerWebExchange withoutIdentityHeaders(ServerWebExchange exchange) {
        return exchange.mutate().request(builder -> builder.headers(headers -> {
            IDENTITY_HEADERS.forEach(headers::remove);
        })).build();
    }

    private ServerWebExchange forwardIdentity(ServerWebExchange exchange, Claims claims) {
        String customerId = claims.getSubject();
        String email = claims.get("email", String.class);
        String displayName = claims.get("displayName", String.class);
        String role = claims.get(ROLE_CLAIM, String.class);
        return exchange.mutate().request(builder -> builder.headers(headers -> {
            IDENTITY_HEADERS.forEach(headers::remove);
            headers.set(CUSTOMER_ID_HEADER, customerId);
            if (email != null) {
                headers.set(CUSTOMER_EMAIL_HEADER, toHeaderValue(email));
            }
            if (displayName != null) {
                headers.set(CUSTOMER_NAME_HEADER, toHeaderValue(displayName));
            }
            headers.set(USER_ID_HEADER, customerId);
            if (role != null && !role.isBlank()) {
                headers.set(USER_ROLE_HEADER, toHeaderValue(role.trim()));
            }
        })).build();
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange, String detail) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        byte[] body = ("{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,\"detail\":\""
                + detail + "\"}").getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    /**
     * #248: an authenticated caller whose token lacks the ORGANIZER role on an organizer path;
     * mirrors the services' RFC 9457 forbidden answer including the {@code requiredRole} property.
     */
    private Mono<Void> forbidden(ServerWebExchange exchange) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.FORBIDDEN);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        byte[] forbiddenBody = ("{\"type\":\"about:blank\",\"title\":\"Forbidden\",\"status\":403,"
                + "\"detail\":\"the ORGANIZER role is required for this request\","
                + "\"requiredRole\":\"ORGANIZER\"}").getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(forbiddenBody)));
    }

    /**
     * HTTP headers cannot carry characters outside the visible ASCII range, so display names such
     * as {@code Żabka} are percent-encoded in UTF-8; plain ASCII values pass through unchanged.
     */
    private static String toHeaderValue(String value) {
        StringBuilder encoded = new StringBuilder(value.length());
        value.codePoints().forEach(codePoint -> {
            if (codePoint >= 0x20 && codePoint <= 0x7E) {
                encoded.appendCodePoint(codePoint);
            } else {
                for (byte octet : new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8)) {
                    encoded.append('%').append(String.format("%02X", octet));
                }
            }
        });
        return encoded.toString();
    }

    /**
     * One configured path: an optional method restriction plus the {@code PathPattern} matched
     * against the request path; used for both the public and the organizer-only path lists.
     */
    private record MethodPath(HttpMethod method, PathPattern pattern) {

        static MethodPath parse(String entry) {
            String trimmed = entry.trim();
            int separator = trimmed.indexOf(' ');
            if (separator < 0) {
                return new MethodPath(null, PATTERN_PARSER.parse(trimmed));
            }
            HttpMethod method = HttpMethod.valueOf(trimmed.substring(0, separator).trim().toUpperCase(Locale.ROOT));
            return new MethodPath(method, PATTERN_PARSER.parse(trimmed.substring(separator + 1).trim()));
        }

        boolean matches(ServerHttpRequest request) {
            if (method != null && !method.equals(request.getMethod())) {
                return false;
            }
            return pattern.matches(request.getPath());
        }
    }
}
