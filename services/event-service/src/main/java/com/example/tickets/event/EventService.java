package com.example.tickets.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Write side of events, used by organizer endpoints (issue #149). Drafts are created here: the
 * owner is always the authenticated caller, the ticket pool starts at the requested capacity and
 * the event stays invisible to customers until it is published (issue #163). Every lifecycle status
 * change goes through {@link EventStatusGuard} so the rules of the different endpoints stay one
 * table instead of one copy per endpoint.
 */
@Service
class EventService {

    private static final Logger log = LoggerFactory.getLogger(EventService.class);

    private final EventRepository eventRepository;
    private final EventStatusGuard statusGuard;
    private final Clock clock;

    EventService(EventRepository eventRepository, EventStatusGuard statusGuard, Clock clock) {
        this.eventRepository = eventRepository;
        this.statusGuard = statusGuard;
        this.clock = clock;
    }

    /**
     * Persists a DRAFT event owned by {@code principal}. {@code startsAt} has to be strictly in the
     * future compared with the injected clock, otherwise the request is rejected with a field-level
     * 400 (req 3.2).
     */
    @Transactional
    Event createDraft(AuthenticatedPrincipal principal, EventCreateRequest request) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), clock.getZone());
        if (!request.startsAt().isAfter(now)) {
            throw new EventValidationException("startsAt", "must be in the future");
        }
        Event event = new Event();
        event.setName(request.name());
        if (request.description() != null) {
            event.setDescription(request.description());
        }
        event.setVenue(request.venue());
        event.setCity(request.city());
        event.setStartsAt(request.startsAt());
        event.setPrice(request.price());
        event.setAvailableTickets(request.capacity());
        event.setStatus(EventStatus.DRAFT);
        event.setOwnerId(principal.userId());
        event.setCancellationPending(false);
        Event saved = eventRepository.save(event);
        log.info("Created draft event {} with capacity {} for organizer {}",
                saved.getId(), request.capacity(), principal.userId());
        return saved;
    }

    /**
     * Writes the draft {@code id} visible to its customers: the central {@link EventStatusGuard} has
     * to allow {@code DRAFT -> PUBLISHED} (anything else is a 409 naming both statuses), and the
     * start has to lie strictly after the injected clock - a draft whose date already passed is
     * refused with the same field-level 400 shape as creation, naming {@code startsAt} (issue #163,
     * req 3.3-3.4). A foreign owner, an ownerless seeded row and an unknown id all answer the one
     * 404 of the owner-scoped lookup (see {@link #ownedOrThrow}) before the guard ever sees the
     * event (req 4.3).
     *
     * <p>The new status is written through the event's {@code @Version} column inside this
     * transaction and flushed right away, so of two parallel publishes exactly one commits: the
     * loser's versioned update matches no row and surfaces as a concurrency failure that the
     * exception handler reports as 409, before this method logs anything (N6).
     */
    @Transactional
    Event publish(AuthenticatedPrincipal principal, long id) {
        Event event = findOwnedOrThrow(principal, id);
        statusGuard.requirePublishAllowed(event);
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), clock.getZone());
        if (event.getStartsAt() == null || !event.getStartsAt().isAfter(now)) {
            throw new EventValidationException("startsAt", "event date must be in the future");
        }
        event.setStatus(EventStatus.PUBLISHED);
        Event published = eventRepository.saveAndFlush(event);
        log.info("Published event {} of organizer {} starting at {}",
                id, principal.userId(), published.getStartsAt());
        return published;
    }

    /**
     * Every event owned by {@code principal}, in any status, newest first (issue #158, req 4.1).
     */
    @Transactional(readOnly = true)
    List<Event> listOwned(AuthenticatedPrincipal principal) {
        return eventRepository.findOwnedEvents(principal.userId());
    }

    /**
     * The owned event {@code id} or, for a foreign owner, a seeded row without an owner and an
     * unknown id alike, the very same {@link EventNotFoundException} so the three cases cannot be
     * told apart from the response (issue #158, req 4.3).
     */
    @Transactional(readOnly = true)
    Event ownedOrThrow(AuthenticatedPrincipal principal, long id) {
        return findOwnedOrThrow(principal, id);
    }

    /**
     * The owner-scoped lookup behind every organizer endpoint; a write path such as
     * {@link #publish} calls it directly so the whole request stays in its one write transaction.
     */
    private Event findOwnedOrThrow(AuthenticatedPrincipal principal, long id) {
        return eventRepository.findOwnedById(id, principal.userId())
                .orElseThrow(() -> new EventNotFoundException(id));
    }
}
