package com.example.tickets.gateway;

import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.function.Predicate;

/**
 * {@code com.sun.net.httpserver} upstreams and login-token helpers shared by the gateway tests.
 *
 * <p>An upstream answers {@code <prefix>:<request path>} and, when the gateway forwarded the
 * identity headers, appends {@code |customer=<id>|email=<email>|name=<name>|user=<userId>|role=<role>}
 * (only the labels actually present) so tests can assert which identity arrived.
 *
 * <p>Which loopback address actually works is environment specific (some sandboxes refuse IPv4
 * loopback connections), so the bind address and the host the tests and the gateway connect with
 * are probed once instead of being hardcoded to {@code localhost}.
 */
final class TestUpstreams {

    /** Signing key for tokens that must be rejected: never the one the gateway is configured with. */
    static final String WRONG_SECRET = "wrong-signing-secret-used-only-for-negative-tests-8c4d";

    private static final List<String> BIND_CANDIDATES = List.of("0.0.0.0", "0:0:0:0:0:0:0:1", "127.0.0.1");
    private static final List<String> HOST_CANDIDATES = List.of("localhost", "[::1]", "127.0.0.1");

    private static final InetAddress BIND_ADDRESS = resolveBindAddress();
    private static final String LOOPBACK_HOST = resolveLoopbackHost();

    private TestUpstreams() {
    }

    /** Host (already URI-quoted when needed) that reaches {@link #startUpstream(String)} servers. */
    static String host() {
        return LOOPBACK_HOST;
    }

    static String url(HttpServer server) {
        return "http://" + LOOPBACK_HOST + ":" + server.getAddress().getPort();
    }

    static HttpServer startUpstream(String prefix) throws IOException {
        return startUpstream(prefix, path -> false);
    }

    /**
     * Event-service upstream that answers 404 on the paths that moved to the unrouted
     * {@code /internal/events/**} namespace with issue #239, so gateway tests see exactly what the
     * real event-service answers after the move: the former {@code /api/events/{id}/reservations},
     * {@code ticket-release} and {@code seat-hold(s)} paths no longer exist there.
     */
    static HttpServer startEventUpstream() throws IOException {
        return startUpstream("event", path -> path.startsWith("/api/events/")
                && (path.endsWith("/seat-hold") || path.contains("/seat-holds/")
                    || path.endsWith("/reservations") || path.endsWith("/ticket-release")));
    }

    private static HttpServer startUpstream(String prefix, Predicate<String> removedPaths) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(BIND_ADDRESS, 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (removedPaths.test(path)) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            StringBuilder marker = new StringBuilder(prefix).append(':').append(path);
            appendIdentity(marker, "customer", exchange.getRequestHeaders().getFirst("X-Customer-Id"));
            appendIdentity(marker, "email", exchange.getRequestHeaders().getFirst("X-Customer-Email"));
            appendIdentity(marker, "name", exchange.getRequestHeaders().getFirst("X-Customer-Name"));
            appendIdentity(marker, "user", exchange.getRequestHeaders().getFirst("X-User-Id"));
            appendIdentity(marker, "role", exchange.getRequestHeaders().getFirst("X-User-Role"));
            byte[] bytes = marker.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream body = exchange.getResponseBody()) {
                body.write(bytes);
            }
        });
        server.start();
        return server;
    }

    /**
     * A token shaped like the one account-service issues on login: {@code sub} plus email/displayName.
     * A {@code null} customer id leaves the subject out, which the gateway must reject. Tokens
     * issued today carry no {@code role} claim, so this variant forwards no {@code X-User-Role}.
     */
    static String token(String secret, String customerId, Instant expiresAt) {
        return token(secret, customerId, null, expiresAt);
    }

    /** Same token with a {@code role} claim; a {@code null} role leaves the claim out. */
    static String token(String secret, String customerId, String role, Instant expiresAt) {
        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        JwtBuilder builder = Jwts.builder()
                .claim("email", "ada@example.com")
                .claim("displayName", "Ada Lovelace")
                .issuedAt(Date.from(expiresAt.minusSeconds(3600)))
                .expiration(Date.from(expiresAt));
        if (customerId != null) {
            builder.subject(customerId);
        }
        if (role != null) {
            builder.claim("role", role);
        }
        return builder.signWith(key).compact();
    }

    private static void appendIdentity(StringBuilder marker, String label, String value) {
        if (value != null) {
            marker.append('|').append(label).append('=').append(value);
        }
    }

    private static InetAddress resolveBindAddress() {
        for (String candidate : BIND_CANDIDATES) {
            try {
                InetAddress address = InetAddress.getByName(candidate);
                try (ServerSocket probe = new ServerSocket()) {
                    probe.bind(new InetSocketAddress(address, 0));
                    return address;
                }
            } catch (IOException ignored) {
                // Try the next candidate.
            }
        }
        throw new IllegalStateException("No bindable address for the test upstreams");
    }

    private static String resolveLoopbackHost() {
        try (ServerSocket probe = new ServerSocket()) {
            probe.bind(new InetSocketAddress(BIND_ADDRESS, 0));
            int port = probe.getLocalPort();
            for (String candidate : HOST_CANDIDATES) {
                if (canConnect(candidate, port)) {
                    return candidate;
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Unable to probe the loopback address", e);
        }
        throw new IllegalStateException("No loopback address can reach a test server");
    }

    private static boolean canConnect(String host, int port) {
        try (Socket client = new Socket()) {
            client.connect(new InetSocketAddress(InetAddress.getByName(host), port), 200);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
