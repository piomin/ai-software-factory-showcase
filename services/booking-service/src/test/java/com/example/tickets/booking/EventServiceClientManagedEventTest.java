package com.example.tickets.booking;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.GET;

/**
 * The organizer-scoped event read of {@link EventServiceClient} (#248, 5.1, N3, N6) against a
 * mocked event-service: the management view is fetched with the caller's forwarded identity, and
 * every answer that must not distinguish a foreign event (404, refused role) collapses into the
 * same {@link EventNotFoundException}, while an unreachable event-service becomes
 * {@link ServiceUnavailableException} so check-in can answer 503 without touching a ticket.
 */
class EventServiceClientManagedEventTest {

    private static final String BASE_URL = "http://event-service";

    private MockRestServiceServer server;
    private EventServiceClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new EventServiceClient(builder.build());
    }

    @Test
    void getManagedEvent_readsTheManagementViewForwardingTheCallerIdentity() {
        server.expect(requestTo(BASE_URL + "/api/events/7/management"))
                .andExpect(method(GET))
                .andExpect(header("X-User-Id", "42"))
                .andExpect(header("X-User-Role", "ORGANIZER"))
                .andRespond(withSuccess("""
                        {"id": 7, "name": "Jazz Evening", "description": "d", "venue": "v", "city": "c",
                         "startsAt": "2026-06-01T19:30:00", "price": 120.00, "capacity": 50,
                         "availableTickets": 40, "soldTickets": 10, "status": "PUBLISHED",
                         "ownerId": 42, "cancelReason": null, "cancellationPending": false}
                        """, MediaType.APPLICATION_JSON));

        OrganizerEventDetails event = client.getManagedEvent(7L, 42L, "ORGANIZER");

        assertThat(event).isEqualTo(new OrganizerEventDetails(7L, "PUBLISHED", LocalDateTime.of(2026, 6, 1, 19, 30)));
        server.verify();
    }

    @Test
    void getManagedEvent_unknownEvent_throwsEventNotFound() {
        server.expect(requestTo(BASE_URL + "/api/events/99/management"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"status\": 404, \"title\": \"Event Not Found\"}"));

        assertThatThrownBy(() -> client.getManagedEvent(99L, 42L, "ORGANIZER"))
                .isInstanceOf(EventNotFoundException.class);
        server.verify();
    }

    /**
     * A refused role upstream must not be distinguishable from a missing event either - check-in
     * would only ever get here for a verified ORGANIZER, but if it ever does, nothing leaks.
     */
    @Test
    void getManagedEvent_refusedRoleUpstream_throwsEventNotFound() {
        server.expect(requestTo(BASE_URL + "/api/events/7/management"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"status\": 403, \"title\": \"Forbidden\"}"));

        assertThatThrownBy(() -> client.getManagedEvent(7L, 42L, "ORGANIZER"))
                .isInstanceOf(EventNotFoundException.class);
        server.verify();
    }

    @Test
    void getManagedEvent_eventServiceDown_throwsServiceUnavailable() {
        server.expect(requestTo(BASE_URL + "/api/events/7/management"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> client.getManagedEvent(7L, 42L, "ORGANIZER"))
                .isInstanceOf(ServiceUnavailableException.class);
        server.verify();
    }
}
