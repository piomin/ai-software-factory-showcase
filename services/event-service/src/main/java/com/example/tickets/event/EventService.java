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
    private final SeatHoldRepository seatHoldRepository;
    private final EventStatusGuard statusGuard;
    private final Clock clock;

    EventService(EventRepository eventRepository, SeatHoldRepository seatHoldRepository,
                 EventStatusGuard statusGuard, Clock clock) {
        this.eventRepository = eventRepository;
        this.seatHoldRepository = seatHoldRepository;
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
     * Rewrites every editable field of the caller's own draft {@code id} in place (issue #168,
     * req 4.4). The owner-scoped lookup runs first, so a foreign owner, an ownerless seeded row and
     * an unknown id all answer the one 404 (see {@link #ownedOrThrow}) before the event is even
     * inspected. The central {@link EventStatusGuard} then has to allow the {@code EDIT} action, so
     * a lifecycle state that does not permit editing is refused with its usual 409 naming the
     * status. Only then the same rules as creation apply: {@code startsAt} has to be strictly in the
     * future compared with the injected clock (field-level 400 naming {@code startsAt}, req 3.2), and
     * the new capacity has to cover the tickets already sold - a draft only ever holds reservations
     * once it was published, so shrinking it below {@code soldTickets} would make the ticket pool
     * inconsistent and is rejected with a field-level 400 naming {@code capacity}. The pool is then
     * reset so that {@code availableTickets + soldTickets} equals the new capacity: with nothing sold
     * the whole capacity is free again, otherwise the sold tickets stay reserved. The mutation runs
     * on the managed entity and is flushed by the surrounding transaction.
     */
    @Transactional
    Event updateDraft(AuthenticatedPrincipal principal, long id, EventUpdateRequest request) {
        Event event = findOwnedOrThrow(principal, id);
        statusGuard.requireEditAllowed(event);
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), clock.getZone());
        if (request.startsAt() == null || !request.startsAt().isAfter(now)) {
            throw new EventValidationException("startsAt", "must be in the future");
        }
        if (request.capacity() < event.getSoldTickets()) {
            throw new EventValidationException("capacity",
                    "must not be below the " + event.getSoldTickets() + " tickets already sold");
        }
        event.setName(request.name());
        if (request.description() != null) {
            event.setDescription(request.description());
        }
        event.setVenue(request.venue());
        event.setCity(request.city());
        event.setStartsAt(request.startsAt());
        event.setPrice(request.price());
        if (event.getSoldTickets() == 0) {
            event.setAvailableTickets(request.capacity());
        } else {
            event.setAvailableTickets(request.capacity() - event.getSoldTickets());
        }
        log.info("Updated draft event {} of organizer {} to capacity {} sold {}",
                id, principal.userId(), request.capacity(), event.getSoldTickets());
        return event;
    }

    /**
     * Deletes the caller's own draft {@code id} outright (issue #168, req 4.7). The owner-scoped
     * lookup answers the one 404 for a foreign, seeded or unknown id; the {@link EventStatusGuard}
     * then rejects anything but a {@code DRAFT} with its 409, so a published event has to be
     * cancelled instead of deleted and an already deleted one simply is not found. A draft is only
     * really removed while it handed no tickets to customers ({@code soldTickets == 0}) and no seat
     * hold was ever issued for it; a draft that already has sold tickets or an open reservation
     * answers 409 through {@link EventHasTicketsException} telling the owner to cancel instead, so
     * an existing reservation is never orphaned. Only a draft with nothing at stake is deleted.
     */
    @Transactional
    void deleteDraft(AuthenticatedPrincipal principal, long id) {
        Event event = findOwnedOrThrow(principal, id);
        statusGuard.requireDeleteAllowed(event);
        boolean hasHold = seatHoldRepository.existsByEventId(id);
        if (event.getSoldTickets() > 0 || hasHold) {
            throw new EventHasTicketsException("Event " + id + " already has " + event.getSoldTickets()
                    + " tickets taken" + (hasHold ? " and an open seat hold" : "")
                    + "; cancel the event instead of deleting it");
        }
        eventRepository.delete(event);
        log.info("Deleted empty draft event {} of organizer {}", id, principal.userId());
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
