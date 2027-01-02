package com.example.tickets.booking;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.POST;

/**
 * The seat-level calls of {@link EventServiceClient} against a mocked event-service (#156): the URLs
 * they ride, and which typed exception each answer becomes - most of all the 409 of a refused hold,
 * whose unavailable seats have to survive the hop so the booking API can hand them to the caller
 * (req 4.2, 6.4).
 */
class EventServiceClientSeatHoldTest {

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
    void releaseSeats_postsTheReleaseEndpointOfThatHold() {
        server.expect(requestTo(BASE_URL + "/internal/events/7/seat-holds/hold-1/release"))
                .andExpect(method(POST))
                .andRespond(withSuccess());

        client.releaseSeats(7L, "hold-1");

        server.verify();
    }

    @Test
    void sellSeats_postsTheSellEndpointOfThatHold() {
        server.expect(requestTo(BASE_URL + "/internal/events/7/seat-holds/hold-1/sell"))
                .andExpect(method(POST))
                .andRespond(withSuccess());

        client.sellSeats(7L, "hold-1");

        server.verify();
    }

    @Test
    void releaseSeats_unknownHold_throwsSeatHoldNotFound() {
        server.expect(requestTo(BASE_URL + "/internal/events/7/seat-holds/gone/release"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("""
                                {"status": 404, "title": "Seat Hold Not Found",
                                 "detail": "Seat hold not found for id: gone"}
                                """));

        assertThatThrownBy(() -> client.releaseSeats(7L, "gone"))
                .isInstanceOf(SeatHoldNotFoundException.class)
                .hasMessageContaining("gone");
        server.verify();
    }

    @Test
    void sellSeats_seatsNoLongerHeld_throwsSeatHoldConflictCarryingTheReason() {
        server.expect(requestTo(BASE_URL + "/internal/events/7/seat-holds/hold-2/sell"))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("""
                                {"status": 409, "title": "Seat Hold Not Sellable",
                                 "detail": "Seat hold hold-2 cannot be sold: its seats are not all HELD"}
                                """));

        assertThatThrownBy(() -> client.sellSeats(7L, "hold-2"))
                .isInstanceOf(SeatHoldConflictException.class)
                .hasMessageContaining("hold-2")
                .hasMessageContaining("not all HELD");
        server.verify();
    }

    @Test
    void sellSeats_eventServiceDown_throwsServiceUnavailable() {
        server.expect(requestTo(BASE_URL + "/internal/events/7/seat-holds/hold-3/sell"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> client.sellSeats(7L, "hold-3"))
                .isInstanceOf(ServiceUnavailableException.class);
        server.verify();
    }

    /**
     * Positive case (req 4.2, 6.4): the seats event-service names in its 409 Problem Details become
     * the payload of {@link SeatsUnavailableException}.
     */
    @Test
    void holdSeats_rejectedWithUnavailableSeats_reportsThoseSeats() {
        server.expect(requestTo(BASE_URL + "/internal/events/9/seat-hold"))
                .andExpect(method(POST))
                .andExpect(jsonPath("$.seats[0]").value(101))
                .andExpect(jsonPath("$.seats[1]").value(102))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("""
                                {
                                  "type": "about:blank",
                                  "title": "Seats unavailable",
                                  "status": 409,
                                  "detail": "Seats are not available",
                                  "unavailableSeats": [
                                    {"id": 101, "sectorName": "Parterre", "row": "A", "number": 5,
                                     "status": "SOLD", "futureField": "ignored"},
                                    {"id": 102, "sectorName": "Tribune", "row": "B", "number": 3,
                                     "status": "HELD"}
                                  ]
                                }
                                """));

        assertThatThrownBy(() -> client.holdSeats(9L, List.of(101L, 102L)))
                .isInstanceOfSatisfying(SeatsUnavailableException.class, ex -> {
                    assertThat(ex.getStatusCode().value()).isEqualTo(409);
                    assertThat(ex.getReason()).contains("seat 101").contains("SOLD");
                    assertThat(ex.getUnavailableSeats()).containsExactly(
                            new UnavailableSeat(101L, "Parterre", "A", 5, "SOLD"),
                            new UnavailableSeat(102L, "Tribune", "B", 3, "HELD"));
                });
        server.verify();
    }

    /**
     * Robustness: an event-service that answers 409 without naming seats, or with a body this
     * service cannot read, still produces the conflict - just without the seat list.
     */
    @Test
    void holdSeats_rejectedWithoutSeatList_reportsAConflictWithoutSeats() {
        server.expect(requestTo(BASE_URL + "/internal/events/9/seat-hold"))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.TEXT_PLAIN)
                        .body("no problem details here"));

        assertThatThrownBy(() -> client.holdSeats(9L, List.of(101L)))
                .isInstanceOfSatisfying(SeatsUnavailableException.class, ex ->
                        assertThat(ex.getUnavailableSeats()).isEmpty());
        server.verify();
    }

    @Test
    void holdSeats_accepted_returnsTheHoldWithItsPrices() {
        server.expect(requestTo(BASE_URL + "/internal/events/9/seat-hold"))
                .andExpect(method(POST))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {
                                  "holdId": "hold-9",
                                  "seats": [
                                    {"id": 101, "sectorName": "Parterre", "row": "A", "number": 1,
                                     "price": 40.00, "status": "HELD"}
                                  ],
                                  "totalAmount": 40.00
                                }
                                """));

        SeatHoldResponse hold = client.holdSeats(9L, List.of(101L));

        assertThat(hold.holdId()).isEqualTo("hold-9");
        assertThat(hold.totalAmount()).isEqualByComparingTo(new BigDecimal("40.00"));
        assertThat(hold.seats()).extracting(SeatHoldSeatResponse::id).containsExactly(101L);
        server.verify();
    }
}
