package com.example.tickets.booking;

import java.time.LocalDateTime;

/**
 * The organizer-scoped event view booking-service reads from event-service's
 * {@code GET /api/events/{id}/management} to verify a check-in (#248, 5.1, N3): only what the
 * check-in decision needs - the lifecycle status and the Warsaw-local start. event-service answers
 * that endpoint 404 for an event the caller does not own and for an unknown id alike, so booking-
 * service never has to compare owner ids itself and never reads an event table (N3). Unknown
 * properties of the management view are ignored on purpose: a newer event-service must not break an
 * older booking-service.
 *
 * @param id       id of the event
 * @param status   lifecycle status name as event-service reports it, e.g. {@code PUBLISHED}
 * @param startsAt start as stored by event-service: Warsaw-local without offset (assumption 4)
 */
public record OrganizerEventDetails(long id, String status, LocalDateTime startsAt) {
}
