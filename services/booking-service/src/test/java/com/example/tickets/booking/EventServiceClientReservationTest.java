package com.example.tickets.booking;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.POST;

/**
 * The ticket-count calls of {@link EventServiceClient} against a mocked event-service (#239): they
 * now ride the unrouted {@code /internal/events/**} namespace, so a browser token reaching them
 * through the gateway is impossible. These tests pin the URIs the client posts to and the typed
 * exceptions the answers become.
 */
class EventServiceClientReservationTest {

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
    void reserveTickets_postsTheInternalReservationEndpoint() {
        server.expect(requestTo(BASE_URL + "/internal/events/7/reservations"))
                .andExpect(method(POST))
                .andExpect(jsonPath("$.tickets").value(2))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {"ticketsReserved": 2, "availableTickets": 4998}
                                """));

        EventReservationResponse response = client.reserveTickets(7L, 2);

        assertThat(response.ticketsReserved()).isEqualTo(2);
        assertThat(response.availableTickets()).isEqualTo(4998);
        server.verify();
    }

    @Test
    void reserveTickets_unknownEvent_throwsEventNotFound() {
        server.expect(requestTo(BASE_URL + "/internal/events/999/reservations"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("""
                                {"status": 404, "title": "Event Not Found",
                                 "detail": "Event not found for id: 999"}
                                """));

        assertThatThrownBy(() -> client.reserveTickets(999L, 2))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessageContaining("999");
        server.verify();
    }

    @Test
    void releaseTickets_postsTheInternalTicketReleaseEndpoint() {
        server.expect(requestTo(BASE_URL + "/internal/events/7/ticket-release"))
                .andExpect(method(POST))
                .andExpect(jsonPath("$.tickets").value(2))
                .andRespond(withSuccess());

        client.releaseTickets(7L, 2);

        server.verify();
    }

    @Test
    void releaseTickets_unknownEvent_throwsEventNotFound() {
        server.expect(requestTo(BASE_URL + "/internal/events/999/ticket-release"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("""
                                {"status": 404, "title": "Event Not Found",
                                 "detail": "Event not found for id: 999"}
                                """));

        assertThatThrownBy(() -> client.releaseTickets(999L, 2))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessageContaining("999");
        server.verify();
    }
}
