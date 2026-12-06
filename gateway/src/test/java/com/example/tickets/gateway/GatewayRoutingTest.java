package com.example.tickets.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRoutingTest {

    private static final HttpServer EVENT_UPSTREAM;
    private static final HttpServer BOOKING_UPSTREAM;

    static {
        try {
            EVENT_UPSTREAM = TestUpstreams.startUpstream("event");
            BOOKING_UPSTREAM = TestUpstreams.startUpstream("booking");
        } catch (IOException e) {
            throw new IllegalStateException("Unable to start test upstreams", e);
        }
    }

    @LocalServerPort
    private int port;

    @Value("${account.jwt.secret}")
    private String jwtSecret;

    private WebTestClient client;

    @BeforeEach
    void setUp() {
        client = WebTestClient.bindToServer().baseUrl("http://" + TestUpstreams.host() + ":" + port).build();
    }

    @AfterAll
    static void stopUpstreams() {
        EVENT_UPSTREAM.stop(0);
        BOOKING_UPSTREAM.stop(0);
    }

    @DynamicPropertySource
    static void upstreamUrls(DynamicPropertyRegistry registry) {
        registry.add("EVENT_SERVICE_URL", () -> TestUpstreams.url(EVENT_UPSTREAM));
        registry.add("BOOKING_SERVICE_URL", () -> TestUpstreams.url(BOOKING_UPSTREAM));
    }

    @Test
    void routesEventRequestsToEventService() {
        client.get().uri("/api/events")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("event:/api/events");
    }

    @Test
    void routesBookingRequestsToBookingService() {
        client.get().uri("/api/bookings/42")
                .header(HttpHeaders.AUTHORIZATION, "Bearer "
                        + TestUpstreams.token(jwtSecret, "42", Instant.now().plus(Duration.ofHours(1))))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("booking:/api/bookings/42|customer=42|email=ada@example.com|name=Ada Lovelace");
    }

    @Test
    void returnsNotFoundWhenNoRouteMatches() {
        client.get().uri("/api/unknown")
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void exposesHealthEndpoint() {
        client.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP");
    }
}
