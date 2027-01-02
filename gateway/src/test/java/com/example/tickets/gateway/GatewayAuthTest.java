package com.example.tickets.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Gateway authentication (issue #118): public event and account endpoints stay open, everything
 * else needs a valid token signed with the shared secret, and the identity forwarded upstream -
 * {@code X-Customer-*} plus the {@code X-User-Id} / {@code X-User-Role} pair of issue #143 -
 * always comes from the token and never from the client.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayAuthTest {

    private static final HttpServer EVENT_UPSTREAM;
    private static final HttpServer BOOKING_UPSTREAM;
    private static final HttpServer ACCOUNT_UPSTREAM;

    static {
        try {
            EVENT_UPSTREAM = TestUpstreams.startUpstream("event");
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

    @Autowired
    private GatewayAuthProperties authProperties;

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
    void listsEventsWithoutToken() {
        client.get().uri("/api/events")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("event:/api/events");
    }

    @Test
    void readsEventDetailsWithoutToken() {
        client.get().uri("/api/events/7")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("event:/api/events/7");
    }

    @Test
    void readsEventSeatMapWithoutToken() {
        client.get().uri("/api/events/7/seats")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("event:/api/events/7/seats");
    }

    @Test
    void registersWithoutToken() {
        client.post().uri("/api/accounts/register")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("account:/api/accounts/register");
    }

    @Test
    void loginsWithoutToken() {
        client.post().uri("/api/accounts/login")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("account:/api/accounts/login");
    }

    @Test
    void exposesActuatorWithoutToken() {
        client.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void rejectsBookingWithoutToken() {
        client.get().uri("/api/bookings/1")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody()).contains("\"status\":401"));
    }

    @Test
    void rejectsBookingWithExpiredToken() {
        String expired = TestUpstreams.token(jwtSecret, "42", Instant.now().minus(Duration.ofMinutes(5)));
        client.get().uri("/api/bookings/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody()).contains("invalid or expired"));
    }

    @Test
    void rejectsBookingWithTokenSignedWithWrongSecret() {
        String foreignSigned = TestUpstreams.token(TestUpstreams.WRONG_SECRET, "42",
                Instant.now().plus(Duration.ofHours(1)));
        client.get().uri("/api/bookings/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + foreignSigned)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void rejectsBookingWithMalformedToken() {
        client.get().uri("/api/bookings/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void rejectsBookingWithTokenWithoutCustomerId() {
        String withoutSubject = TestUpstreams.token(jwtSecret, null, Instant.now().plus(Duration.ofHours(1)));
        client.get().uri("/api/bookings/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + withoutSubject)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void rejectsOrganizerWriteWithoutToken() {
        client.post().uri("/api/events/7/publish")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody()).contains("\"status\":401"));
    }

    @Test
    void rejectsAuthenticatedAccountEndpointWithoutToken() {
        client.get().uri("/api/accounts/me")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void rejectsRegisterForAnyOtherMethodThanPost() {
        client.get().uri("/api/accounts/register")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void forwardsValidTokenToUpstreamWithIdentityFromClaims() {
        client.get().uri("/api/bookings/1")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("booking:/api/bookings/1|customer=42|email=ada@example.com|name=Ada Lovelace|user=42");
    }

    @Test
    void forwardsRoleClaimAsUserRoleHeader() {
        client.get().uri("/api/bookings/1")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "ORGANIZER"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("booking:/api/bookings/1|customer=42|email=ada@example.com|name=Ada Lovelace"
                        + "|user=42|role=ORGANIZER");
    }

    @Test
    void forwardsAccountProfileRequestWithIdentityFromClaims() {
        client.get().uri("/api/accounts/me")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("7"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("account:/api/accounts/me|customer=7|email=ada@example.com|name=Ada Lovelace|user=7");
    }

    @Test
    void replacesClientSuppliedIdentityHeadersWithTheOnesFromTheToken() {
        client.get().uri("/api/bookings/1")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42"))
                .header("X-Customer-Id", "999")
                .header("X-Customer-Email", "spoofed@example.com")
                .header("X-Customer-Name", "Mallory")
                .header("X-User-Id", "hacker")
                .header("X-User-Role", "ORGANIZER")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .isEqualTo("booking:/api/bookings/1|customer=42|email=ada@example.com|name=Ada Lovelace|user=42")
                        .doesNotContain("999")
                        .doesNotContain("spoofed")
                        .doesNotContain("Mallory")
                        .doesNotContain("hacker")
                        .doesNotContain("ORGANIZER"));
    }

    @Test
    void doesNotForwardClientSuppliedIdentityHeadersOnPublicPaths() {
        client.get().uri("/api/events")
                .header("X-Customer-Id", "999")
                .header("X-User-Id", "hacker")
                .header("X-User-Role", "ORGANIZER")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("event:/api/events");
    }

    @Test
    void bindsPublicPathsFromConfiguration() {
        assertThat(authProperties.publicPaths()).containsExactlyInAnyOrder(
                "GET /api/events",
                "GET /api/events/{id:[0-9]+}",
                "GET /api/events/{id:[0-9]+}/seats",
                "/api/auth/**",
                "POST /api/accounts/register",
                "POST /api/accounts/login",
                "/actuator/**");
    }

    /**
     * #248: the organizer-paths list is configuration, too - the gateway gate for the check-in
     * door endpoint stays overridable instead of hardcoded. #251 added the ticket roster path.
     */
    @Test
    void bindsOrganizerPathsFromConfiguration() {
        assertThat(authProperties.organizerPaths())
                .containsExactly("POST /api/events/{eventId}/check-in",
                        "GET /api/events/{eventId}/tickets");
    }

    /** #248: an authenticated CUSTOMER is refused at the gateway, before any service sees it. */
    @Test
    void rejectsCheckInWithCustomerTokenWithRfc9457Forbidden() {
        client.post().uri("/api/events/7/check-in")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .contains("\"status\":403")
                        .contains("\"title\":\"Forbidden\"")
                        .contains("\"requiredRole\":\"ORGANIZER\""));
    }

    /** #248: today's login tokens carry no role claim - absence is a refusal, not a pass. */
    @Test
    void rejectsCheckInWithTokenWithoutRoleClaim() {
        client.post().uri("/api/events/7/check-in")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42"))
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void forwardsCheckInWithOrganizerToken() {
        client.post().uri("/api/events/7/check-in")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("7", "ORGANIZER"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .startsWith("booking:/api/events/7/check-in")
                        .contains("|user=7|role=ORGANIZER"));
    }

    /** The gate covers exactly the configured method; the same path stays normally protected. */
    @Test
    void doesNotRoleGateOtherMethodsOnTheCheckInPath() {
        client.get().uri("/api/events/7/check-in")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .startsWith("booking:/api/events/7/check-in")
                        .contains("|user=42|role=CUSTOMER"));
    }

    /** #251: the organizer ticket roster needs a token like any protected path. */
    @Test
    void rejectsTicketListWithoutToken() {
        client.get().uri("/api/events/7/tickets")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    /** #251: an authenticated CUSTOMER is refused the roster at the gateway, before any service sees it. */
    @Test
    void rejectsTicketListWithCustomerTokenWithRfc9457Forbidden() {
        client.get().uri("/api/events/7/tickets")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("42", "CUSTOMER"))
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .contains("\"status\":403")
                        .contains("\"title\":\"Forbidden\"")
                        .contains("\"requiredRole\":\"ORGANIZER\""));
    }

    /** #251: only the configured GET on the tickets path is role-gated; a token-less method match stays protected. */
    @Test
    void forwardsTicketListWithOrganizerToken() {
        client.get().uri("/api/events/7/tickets")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("7", "ORGANIZER"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .consumeWith(result -> assertThat(result.getResponseBody())
                        .startsWith("booking:/api/events/7/tickets")
                        .contains("|user=7|role=ORGANIZER"));
    }

    private String bearerFor(String customerId) {
        return bearerFor(customerId, null);
    }

    private String bearerFor(String customerId, String role) {
        return "Bearer " + TestUpstreams.token(jwtSecret, customerId, role,
                Instant.now().plus(Duration.ofHours(1)));
    }
}
