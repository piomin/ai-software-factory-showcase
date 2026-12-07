package com.example.tickets.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * The one call {@link EventCancellationClient} makes (issue #174, req 5.2-5.5) against a mocked
 * booking-service: the URL it rides - the internal sweep endpoint outside {@code /api/**}, so no gateway
 * in between - and which typed outcome each answer becomes. What matters most is that every answer which
 * leaves event-service unable to tell whether the refunds went through becomes
 * {@link BookingServiceUnavailableException}, because that is what keeps the cancellation pending for a
 * retry instead of reporting a finished cancellation.
 */
class EventCancellationClientTest {

    private static final String BASE_URL = "http://booking-service";
    private static final String SWEEP_URL = BASE_URL + "/internal/reservations/cancel-event/42";

    private MockRestServiceServer server;
    private EventCancellationClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new EventCancellationClient(builder.build());
    }

    /**
     * Positive case: the sweep of an event whose every reservation is settled answers 200 with
     * {@code complete=true}, and the counters come through so the log line can name them. The body also
     * carries a field this service does not know, which an older booking-service must survive.
     */
    @Test
    void cancelEvent_postsTheInternalSweepEndpointAndReadsACompleteSummary() {
        server.expect(requestTo(SWEEP_URL))
                .andExpect(method(POST))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {
                                  "eventId": 42,
                                  "cancelledPending": 2,
                                  "refunded": 3,
                                  "skippedExpired": 1,
                                  "alreadyCancelled": 0,
                                  "complete": true,
                                  "nextFieldFromTheFuture": "ignored"
                                }
                                """));

        EventCancellationSummary summary = client.cancelEvent(42L);

        assertThat(summary.eventId()).isEqualTo(42L);
        assertThat(summary.complete()).isTrue();
        assertThat(summary.cancelledPending()).isEqualTo(2);
        assertThat(summary.refunded()).isEqualTo(3);
        assertThat(summary.skippedExpired()).isEqualTo(1);
        assertThat(summary.alreadyCancelled()).isZero();
        server.verify();
    }

    /**
     * The answer that decides the organizer sees 202: a sweep that could not finish is not an error, it
     * is a summary with {@code complete=false} that the caller has to retry.
     */
    @Test
    void cancelEvent_incompleteSweep_isReportedThroughTheSummaryNotAnException() {
        server.expect(requestTo(SWEEP_URL))
                .andRespond(withSuccess("""
                        {"eventId": 42, "cancelledPending": 0, "refunded": 1, "skippedExpired": 0,
                         "alreadyCancelled": 0, "complete": false}
                        """, MediaType.APPLICATION_JSON));

        EventCancellationSummary summary = client.cancelEvent(42L);

        assertThat(summary.complete()).isFalse();
        server.verify();
    }

    @Test
    void cancelEvent_bookingServiceAnswersServiceUnavailable_becomesTypedException() {
        server.expect(requestTo(SWEEP_URL))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> client.cancelEvent(42L))
                .isInstanceOf(BookingServiceUnavailableException.class)
                .hasMessageContaining("42")
                .hasMessageContaining("503");
        server.verify();
    }

    @Test
    void cancelEvent_bookingServiceFailsWith500_becomesTypedException() {
        server.expect(requestTo(SWEEP_URL))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.cancelEvent(42L))
                .isInstanceOf(BookingServiceUnavailableException.class);
        server.verify();
    }

    /** A refused connection never even reaches an HTTP answer, and must not look like a finished cancel. */
    @Test
    void cancelEvent_bookingServiceUnreachable_becomesTypedException() {
        server.expect(requestTo(SWEEP_URL))
                .andRespond(request -> {
                    throw new ResourceAccessException("Connection refused");
                });

        assertThatThrownBy(() -> client.cancelEvent(42L))
                .isInstanceOf(BookingServiceUnavailableException.class)
                .hasCauseInstanceOf(ResourceAccessException.class);
        server.verify();
    }

    /** A 2xx without a summary says nothing about the refunds, so it counts as "could not tell". */
    @Test
    void cancelEvent_emptyAnswer_becomesTypedException() {
        server.expect(requestTo(SWEEP_URL)).andRespond(withSuccess());

        assertThatThrownBy(() -> client.cancelEvent(42L))
                .isInstanceOf(BookingServiceUnavailableException.class)
                .hasMessageContaining("without a summary");
        server.verify();
    }

    /**
     * Booking-service documents the sweep as always answering 200, so an unexpected client error is a bug
     * rather than something a retry can fix: it stays visible instead of silently keeping the event
     * pending forever.
     */
    @Test
    void cancelEvent_unexpectedClientError_isNotSwallowedIntoTypedException() {
        server.expect(requestTo(SWEEP_URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> client.cancelEvent(42L))
                .isInstanceOf(RestClientResponseException.class)
                .isNotInstanceOf(BookingServiceUnavailableException.class);
        server.verify();
    }
}
