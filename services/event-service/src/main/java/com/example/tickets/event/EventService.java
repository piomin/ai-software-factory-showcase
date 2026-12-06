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
 * the event stays invisible to customers until a later endpoint publishes it.
 */
@Service
class EventService {

    private static final Logger log = LoggerFactory.getLogger(EventService.class);

    private final EventRepository eventRepository;
    private final Clock clock;

    EventService(EventRepository eventRepository, Clock clock) {
        this.eventRepository = eventRepository;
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
        return eventRepository.findOwnedById(id, principal.userId())
                .orElseThrow(() -> new EventNotFoundException(id));
    }
}
