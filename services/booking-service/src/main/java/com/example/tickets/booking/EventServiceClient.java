package com.example.tickets.booking;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.net.URI;
import java.util.List;

class EventServiceClient {

    private static final Logger log = LoggerFactory.getLogger(EventServiceClient.class);

    /**
     * Reads the Problem Details of a refused seat hold. Unknown properties are ignored so a newer
     * event-service cannot break an older booking-service.
     */
    private static final ObjectMapper PROBLEM_DETAILS_MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private static final TypeReference<List<UnavailableSeat>> UNAVAILABLE_SEATS =
            new TypeReference<>() {
            };

    private final RestClient restClient;

    EventServiceClient(String baseUrl) {
        this(RestClient.create(baseUrl));
    }

    EventServiceClient(RestClient restClient) {
        this.restClient = restClient;
    }

    EventDetails getEvent(long eventId) {
        try {
            URI uri = URI.create("/api/events/" + eventId);
            return restClient.get()
                    .uri(uri)
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (req, res) -> {
                        throw new EventNotFoundException(eventId);
                    })
                    .onStatus(status -> status.value() == 503, (req, res) -> {
                        throw new ServiceUnavailableException("Event service is unavailable");
                    })
                    .body(EventDetails.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 503) {
                throw new ServiceUnavailableException("Event service is unavailable");
            }
            throw e;
        }
    }

    /**
     * Reads the organizer-scoped management view of an event (#248, 5.1, N3), forwarding the caller's
     * gateway-injected identity so event-service applies its own owner check: an event of another
     * organizer, a seeded event without an owner and an unknown id are all answered 404 there and
     * become the same {@link EventNotFoundException} here, so a check-in can never probe whose event
     * an id is; a refused role is collapsed into that same 404 for good measure. A 503 or a failing
     * call becomes {@link ServiceUnavailableException} so the check-in answers 503 without touching
     * any ticket (N6).
     */
    OrganizerEventDetails getManagedEvent(long eventId, long userId, String role) {
        try {
            URI uri = URI.create("/api/events/" + eventId + "/management");
            return restClient.get()
                    .uri(uri)
                    .header("X-User-Id", String.valueOf(userId))
                    .header("X-User-Role", role == null ? "" : role)
                    .retrieve()
                    .onStatus(status -> status.value() == 404 || status.value() == 403, (req, res) -> {
                        throw new EventNotFoundException(eventId);
                    })
                    .onStatus(status -> status.value() == 503, (req, res) -> {
                        throw new ServiceUnavailableException("Event service is unavailable");
                    })
                    .body(OrganizerEventDetails.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 503) {
                throw new ServiceUnavailableException("Event service is unavailable");
            }
            throw e;
        }
    }

    void releaseTickets(long eventId, int tickets) {
        try {
            URI uri = URI.create("/internal/events/" + eventId + "/ticket-release");
            restClient.post()
                    .uri(uri)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(new TicketReleaseRequest(tickets))
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (req, res) -> {
                        throw new EventNotFoundException(eventId);
                    })
                    .onStatus(status -> status.value() == 503, (req, res) -> {
                        throw new ServiceUnavailableException("Event service is unavailable");
                    })
                    .toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 503) {
                throw new ServiceUnavailableException("Event service is unavailable");
            }
            throw e;
        }
    }

    /**
     * Holds the given seats of an event atomically (#131) and returns the hold reference the seats
     * are kept under. A 409 means at least one seat is not free - the offending seats are taken from
     * the Problem Details of that answer and carried in {@link SeatsUnavailableException} so the
     * caller sees them (req 4.2, 6.4); a 404 means the event does not exist. Both are reported
     * without the booking being created.
     */
    SeatHoldResponse holdSeats(long eventId, List<Long> seatIds) {
        try {
            URI uri = URI.create("/internal/events/" + eventId + "/seat-hold");
            return restClient.post()
                    .uri(uri)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(new SeatHoldRequest(seatIds))
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (req, res) -> {
                        throw new EventNotFoundException(eventId);
                    })
                    .onStatus(status -> status.value() == 409, (req, res) -> {
                        throw new SeatsUnavailableException(readUnavailableSeats(res));
                    })
                    .onStatus(status -> status.value() == 503, (req, res) -> {
                        throw new ServiceUnavailableException("Event service is unavailable");
                    })
                    .body(SeatHoldResponse.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 503) {
                throw new ServiceUnavailableException("Event service is unavailable");
            }
            throw e;
        }
    }

    /**
     * Frees the seats of a hold (#156), answering 404 when event-service has no such hold for that
     * event and 503 when it is down. event-service frees every seat still carrying this hold
     * reference, whether it is HELD or already SOLD by a payment (#217), so cancelling a confirmed
     * booking returns its seats to the pool. Releasing a hold that was already released is not an
     * error on the event-service side, so a retry after a failed cancel or expiry run is safe.
     */
    void releaseSeats(long eventId, String holdId) {
        postToHold(eventId, holdId, "release");
    }

    /**
     * Sells the seats of a hold (#156), i.e. turns HELD into SOLD on event-service. A 409 means the
     * seats are not all HELD anymore - already sold, released or taken by somebody else.
     */
    void sellSeats(long eventId, String holdId) {
        postToHold(eventId, holdId, "sell");
    }

    private void postToHold(long eventId, String holdId, String action) {
        try {
            URI uri = URI.create("/internal/events/" + eventId + "/seat-holds/" + holdId + "/" + action);
            restClient.post()
                    .uri(uri)
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (req, res) -> {
                        throw new SeatHoldNotFoundException(holdId);
                    })
                    .onStatus(status -> status.value() == 409, (req, res) -> {
                        throw new SeatHoldConflictException(holdId, readDetail(res));
                    })
                    .onStatus(status -> status.value() == 503, (req, res) -> {
                        throw new ServiceUnavailableException("Event service is unavailable");
                    })
                    .toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 503) {
                throw new ServiceUnavailableException("Event service is unavailable");
            }
            throw e;
        }
    }

    /** The seats named in a 409 Problem Details; empty when the answer names none. */
    private static List<UnavailableSeat> readUnavailableSeats(ClientHttpResponse response) {
        try {
            JsonNode unavailableSeats = PROBLEM_DETAILS_MAPPER.readTree(response.getBody())
                    .path("unavailableSeats");
            if (!unavailableSeats.isArray()) {
                return List.of();
            }
            return PROBLEM_DETAILS_MAPPER.convertValue(unavailableSeats, UNAVAILABLE_SEATS);
        } catch (IOException | IllegalArgumentException e) {
            // A body this service cannot read must not hide the conflict the caller has to see.
            log.warn("Could not read the unavailable seats of a 409 seat hold answer: {}", e.toString());
            return List.of();
        }
    }

    /** The {@code detail} of a Problem Details answer, or a generic reason when it has none. */
    private static String readDetail(ClientHttpResponse response) {
        try {
            JsonNode detail = PROBLEM_DETAILS_MAPPER.readTree(response.getBody()).path("detail");
            return detail.isTextual() ? detail.asText() : "the seats are no longer in the expected state";
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Could not read the reason of a rejected seat hold call: {}", e.toString());
            return "the reason could not be read from the event service answer";
        }
    }

    EventReservationResponse reserveTickets(long eventId, int tickets) {
        try {
            URI uri = URI.create("/internal/events/" + eventId + "/reservations");
            return restClient.post()
                    .uri(uri)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(new EventReservationRequest(tickets))
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (req, res) -> {
                        throw new EventNotFoundException(eventId);
                    })
                    .onStatus(status -> status.value() == 409, (req, res) -> {
                        throw new NotEnoughTicketsException(tickets);
                    })
                    .onStatus(status -> status.value() == 503, (req, res) -> {
                        throw new ServiceUnavailableException("Event service is unavailable");
                    })
                    .body(EventReservationResponse.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 503) {
                throw new ServiceUnavailableException("Event service is unavailable");
            }
            throw e;
        }
    }
}
