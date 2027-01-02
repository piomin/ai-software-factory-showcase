package com.example.tickets.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;

/**
 * Talks to booking-service's internal event cancellation endpoint (issue #174, req 5.2-5.5, N2), the
 * mirror image of booking-service's own client into this service: event-service never reads a booking
 * table, it only names the event whose reservations have to go. The endpoint is outside
 * {@code /api/**}, so it is not routed through the gateway and this call goes straight to
 * booking-service at {@code booking-service.url}.
 *
 * <p>The sweep behind that endpoint is idempotent, which is what makes the retry of a failed cancel
 * safe (req 5.5): every reservation that is already cancelled is counted and left alone, so no
 * booking is refunded twice.
 */
class EventCancellationClient {

    private static final Logger log = LoggerFactory.getLogger(EventCancellationClient.class);

    private final RestClient restClient;

    EventCancellationClient(String baseUrl) {
        this(RestClient.create(baseUrl));
    }

    EventCancellationClient(RestClient restClient) {
        this.restClient = restClient;
    }

    /**
     * Cancels and refunds every reservation of {@code eventId} and reports what the sweep did.
     *
     * @throws BookingServiceUnavailableException when booking-service is down, unreachable, answers 5xx
     *                                           or answers without a summary - all of them leave event-service
     *                                           unable to tell whether a refund happened, so the cancellation
     *                                           stays pending and is retried
     * @throws RestClientResponseException       for any other error status: booking-service documents this
     *                                           endpoint as always answering 200, so an unexpected client
     *                                           error is a bug to be seen, not something a retry can fix
     */
    EventCancellationSummary cancelEvent(long eventId) {
        try {
            URI uri = URI.create("/internal/reservations/cancel-event/" + eventId);
            EventCancellationSummary summary = restClient.post()
                    .uri(uri)
                    .retrieve()
                    .onStatus(status -> status.is5xxServerError(), (request, response) -> {
                        throw new BookingServiceUnavailableException(
                                "Booking service answered " + response.getStatusCode().value()
                                        + " for the cancellation of event " + eventId);
                    })
                    .body(EventCancellationSummary.class);
            if (summary == null) {
                throw new BookingServiceUnavailableException(
                        "Booking service answered the cancellation of event " + eventId + " without a summary");
            }
            return summary;
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().is5xxServerError()) {
                throw new BookingServiceUnavailableException(
                        "Booking service is unavailable for the cancellation of event " + eventId, e);
            }
            throw e;
        } catch (ResourceAccessException e) {
            log.warn("Could not reach booking service to cancel the reservations of event {}: {}",
                    eventId, e.toString());
            throw new BookingServiceUnavailableException(
                    "Booking service is unreachable for the cancellation of event " + eventId, e);
        }
    }
}
