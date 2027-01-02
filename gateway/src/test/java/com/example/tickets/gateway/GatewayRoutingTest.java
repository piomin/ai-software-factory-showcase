package com.example.tickets.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Routing of the gateway: every service is reachable under its own path, the login endpoints of
 * account-service are open, service-internal endpoints are not routed at all, and - since
 * issue #143 - a protected call is only forwarded after the gateway verified the token itself and
 * rewrote {@code X-User-Id} / {@code X-User-Role} from it.
 *
 * <p>Issue #151 adds the seat endpoints of #129 and #131: {@code /api/events/{id}/seats},
 * {@code /api/events/{id}/seat-hold} and {@code /api/events/{id}/seat-holds/{holdId}/...} ride the
 * existing {@code event-service} route and seat bookings stay on {@code booking-service}, so no
 * route in {@code application.yml} had to change.
 *
 * <p>Issue #239 moves the inter-service seat and ticket writes back out of the routed namespace to
 * {@code /internal/events/**} on event-service: the gateway still declares no {@code /internal/**}
 * route, so they are unreachable even with a valid token, and the former {@code /api/events/**}
 * paths do not exist on the service any more - the test event upstream answers them with 404 just
 * like the real one after the move.
 *
 * <p>Issue #248 adds the exception to that: {@code POST /api/events/{id}/check-in} is a
 * booking-service endpoint under an event path, served by a dedicated route declared BEFORE the
 * {@code event-service} route - everything else under {@code /api/events/**} must keep landing on
 * event-service.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRoutingTest {

    private static final HttpServer EVENT_UPSTREAM;
    private static final HttpServer BOOKING_UPSTREAM;
    private static final HttpServer ACCOUNT_UPSTREAM;

    static {
        try {
            EVENT_UPSTREAM = TestUpstreams.startEventUpstream();
            BOOKING_UPSTREAM = TestUpstreams.startUpstream("booking");
            ACCOUNT_UPSTREAM = TestUpstreams.startUpstream("account");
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
        ACCOUNT_UPSTREAM.stop(0);
    }

    @DynamicPropertySource
    static void upstreamUrls(DynamicPropertyRegistry registry) {
        registry.add("EVENT_SERVICE_URL", () -> TestUpstreams.url(EVENT_UPSTREAM));
        registry.add("BOOKING_SERVICE_URL", () -> TestUpstreams.url(BOOKING_UPSTREAM));
        registry.add("ACCOUNT_SERVICE_URL", () -> TestUpstreams.url(ACCOUNT_UPSTREAM));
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
                .isEqualTo("booking:/api/bookings/42|customer=42|email=ada@example.com|name=Ada Lovelace|user=42");
    }

    @Test
    void routesAuthRequestsToAccountServiceWithoutToken() {
        client.post().uri("/api/auth/login")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("account:/api/auth/login");
    }

    @Test
    void returnsNotFoundWhenNoRouteMatches() {
        client.get().uri("/api/unknown")
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void doesNotRouteServiceInternalEndpoints() {
        client.get().uri("/internal/reservations")
                .exchange()
                .expectStatus().isNotFound();
        client.post().uri("/internal/reservations/cancel-event/1")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .exchange()
                .expectStatus().isNotFound();
        // #239: event-service's inter-service endpoints are internal too - no token, however valid,
        // gets them through the gateway.
        client.post().uri("/internal/events/1/reservations")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .exchange()
                .expectStatus().isNotFound();
        client.post().uri("/internal/events/1/ticket-release")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .exchange()
                .expectStatus().isNotFound();
        client.post().uri("/internal/events/1/seat-hold")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"seatIds\":[101,102]}")
                .exchange()
                .expectStatus().isNotFound();
        client.post().uri("/internal/events/1/seat-holds/hold-1/sell")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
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

    @Test
    void rejectsEventWriteWithoutTokenWithRfc9457Problem() {
        client.post().uri("/api/events")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .contains("\"status\":401")
                        .contains("\"title\":\"Unauthorized\""));
    }

    @Test
    void rejectsEventWriteWithExpiredToken() {
        String expired = TestUpstreams.token(jwtSecret, "42", "CUSTOMER", Instant.now().minus(Duration.ofMinutes(5)));
        client.post().uri("/api/events")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody()).contains("invalid or expired"));
    }

    @Test
    void rejectsOrganizerPathWithoutToken() {
        client.post().uri("/api/events/7/publish")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void rejectsOwnEventsListingWithoutToken() {
        client.get().uri("/api/events/mine")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void forwardsCustomerTokenWithUserRoleOfCustomer() {
        client.post().uri("/api/events")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("event:/api/events|customer=42|email=ada@example.com|name=Ada Lovelace"
                        + "|user=42|role=CUSTOMER");
    }

    @Test
    void forwardsOrganizerTokenWithUserRoleOfOrganizer() {
        client.post().uri("/api/events/7/publish")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("7", "ORGANIZER"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("event:/api/events/7/publish|customer=7|email=ada@example.com|name=Ada Lovelace"
                        + "|user=7|role=ORGANIZER");
    }

    @Test
    void replacesClientSuppliedUserIdWithTheTokenSubject() {
        client.post().uri("/api/events")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .header("X-User-Id", "hacker")
                .header("X-User-Role", "ORGANIZER")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .isEqualTo("event:/api/events|customer=42|email=ada@example.com|name=Ada Lovelace"
                                + "|user=42|role=CUSTOMER")
                        .doesNotContain("hacker"));
    }

    @Test
    void routesSeatMapReadToEventServiceWithoutToken() {
        client.get().uri("/api/events/1/seats")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("event:/api/events/1/seats");
    }

    /**
     * #239 flipped this from "routesSeatHoldToEventServiceWithForwardedIdentity": the seat writes
     * moved to {@code /internal/events/**}, so on the routed {@code /api/events/**} namespace the
     * event-service answers 404 - even with a valid customer token, nothing reaches a handler any
     * more (the test upstream mimics the moved service).
     */
    @Test
    void formerSeatWritePathsUnderApiEventsNoLongerReachAHandlerEvenWithValidToken() {
        client.post().uri("/api/events/1/seat-hold")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"seatIds\":[101,102]}")
                .exchange()
                .expectStatus().isNotFound();
        client.post().uri("/api/events/1/seat-holds/abc/release")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .exchange()
                .expectStatus().isNotFound();
        client.post().uri("/api/events/1/seat-holds/abc/sell")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .exchange()
                .expectStatus().isNotFound();
    }

    /**
     * #239: the ticket-count calls of booking-service left the routed namespace too - the former
     * paths only ever 404, never forward, whatever token the caller carries.
     */
    @Test
    void formerTicketCountPathsUnderApiEventsNoLongerReachAHandlerEvenWithValidToken() {
        client.post().uri("/api/events/1/reservations")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"tickets\":2}")
                .exchange()
                .expectStatus().isNotFound();
        client.post().uri("/api/events/1/ticket-release")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"tickets\":2}")
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void routesSeatBookingToBookingService() {
        client.post().uri("/api/bookings")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"eventId\":1,\"seatIds\":[101,102]}")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .startsWith("booking:/api/bookings")
                        .contains("|user=42|role=CUSTOMER"));
    }

    /**
     * Even though the seat write handlers moved away (#239), the gateway still demands a token for
     * everything under {@code /api/events/**} that is not public - an anonymous caller is rejected
     * before the unrouted path even matters.
     */
    @Test
    void rejectsSeatWritesWithoutToken() {
        client.post().uri("/api/events/1/seat-hold")
                .exchange()
                .expectStatus().isUnauthorized();
        client.post().uri("/api/events/1/seat-holds/abc/release")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void doesNotRouteLookAlikeSeatPathToEventService() {
        client.get().uri("/api/eventz/1/seats")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(Optional.ofNullable(result.getResponseBody()).orElse(""))
                        .doesNotContain("event:"));
    }

    @Test
    void stripsUserIdAndRoleHeadersOnPublicRoutes() {
        client.get().uri("/api/events")
                .header("X-User-Id", "hacker")
                .header("X-User-Role", "ORGANIZER")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("event:/api/events");
    }

    /** #248: the check-in path is under /api/events but belongs to booking-service. */
    @Test
    void routesCheckInToBookingServiceAheadOfTheEventRoute() {
        client.post().uri("/api/events/7/check-in")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("7", "ORGANIZER"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"code\":\"door-secret\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .startsWith("booking:/api/events/7/check-in")
                        .contains("|user=7|role=ORGANIZER"));
    }

    /** #248: the new specific route must not swallow the rest of the event-service contract. */
    @Test
    void stillRoutesOtherEventPathsToEventServiceAlongsideTheCheckInRoute() {
        client.get().uri("/api/events/7")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("event:/api/events/7");
        client.post().uri("/api/events/7/publish")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("7", "ORGANIZER"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .startsWith("event:/api/events/7/publish"));
    }

    /** #251: like check-in, the organizer ticket list is booking-service data under an event path. */
    @Test
    void routesOrganizerTicketListToBookingServiceAheadOfTheEventRoute() {
        client.get().uri("/api/events/7/tickets")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("7", "ORGANIZER"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .startsWith("booking:/api/events/7/tickets")
                        .contains("|user=7|role=ORGANIZER"));
    }

    @Test
    void rejectsCheckInWithoutToken() {
        client.post().uri("/api/events/7/check-in")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    private String bearerFor(String customerId, String role) {
        return "Bearer " + TestUpstreams.token(jwtSecret, customerId, role, Instant.now().plus(Duration.ofHours(1)));
    }
}
