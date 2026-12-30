package com.example.tickets.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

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
    private final SeatRepository seatRepository;
    private final SectorRepository sectorRepository;
    private final SeatHoldRepository seatHoldRepository;
    private final EventStatusGuard statusGuard;
    private final Clock clock;

    EventService(EventRepository eventRepository, SeatRepository seatRepository,
                 SectorRepository sectorRepository, SeatHoldRepository seatHoldRepository,
                 EventStatusGuard statusGuard, Clock clock) {
        this.eventRepository = eventRepository;
        this.seatRepository = seatRepository;
        this.sectorRepository = sectorRepository;
        this.seatHoldRepository = seatHoldRepository;
        this.statusGuard = statusGuard;
        this.clock = clock;
    }

    /**
     * Persists a DRAFT event owned by {@code principal}. {@code startsAt} has to be strictly in the
     * future compared with the injected clock, otherwise the request is rejected with a field-level
     * 400 (req 3.2).
     *
     * <p>The event never exists without a seating plan (issue #175, req 1.1/1.3): in the very same
     * transaction the event row is written in, the event gets the one default sector of
     * {@link DefaultSeatingPlan} priced with the request's price and {@code capacity} free seats in
     * rows of ten. A rejected or rolled back creation therefore leaves neither an event nor any seat
     * behind, and the seat map of a fresh event is immediately bookable instead of falling back to
     * the legacy {@code availableTickets} counter.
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
        Sector sector = DefaultSeatingPlan.newSector(saved.getId(), request.price());
        List<Seat> seats = DefaultSeatingPlan.newSeats(saved.getId(), sector, request.capacity());
        sectorRepository.save(sector);
        seatRepository.saveAll(seats);
        log.info("Created draft event {} with capacity {} and a default plan of {} seats in sector {} for organizer {}",
                saved.getId(), request.capacity(), seats.size(), sector.getId(), principal.userId());
        return saved;
    }

    /**
     * Rewrites every editable field of the caller's own event {@code id} in place - a draft freely
     * (issue #168, req 4.4) and a published event under the extra rules below (issue #172, req 4.5,
     * 4.6). The owner-scoped lookup runs first, so a foreign owner, an ownerless seeded row and an
     * unknown id all answer the one 404 (see {@link #findOwnedOrThrow}) before the event is even
     * inspected. The central {@link EventStatusGuard} then has to allow the {@code EDIT} action, so a
     * lifecycle state that does not permit editing is refused with its usual 409 naming the status.
     * Only then the shared rules apply: the new capacity has to cover the tickets already sold - a
     * capacity below {@code soldTickets} would make the ticket pool inconsistent and is rejected with
     * a field-level 400 naming {@code capacity} together with the sold and the requested values - and
     * the pool is reset to {@code capacity - soldTickets} so the sold tickets stay reserved while the
     * rest becomes free again.
     *
     * <p>The two status-dependent rules are the start and, for a published event, the price:
     * <ul>
     *   <li>a {@code DRAFT} keeps the creation rule that {@code startsAt} is strictly in the future
     *       (field-level 400 naming {@code startsAt}, req 3.2); a {@code PUBLISHED} event may be moved
     *       to any date, including a past one, because the future-date rule belongs to create and
     *       publish only (req 4.5 / assumption 6);</li>
     *   <li>a {@code PUBLISHED} event whose price is compared with {@link java.math.BigDecimal#compareTo}
     *       may still be repriced while nothing is sold, but the moment {@code soldTickets > 0} the
     *       price the customers booked at is frozen and any attempt to move it is refused with a 409
     *       ({@link EventPriceFrozenException}); sending the unchanged price is accepted. A draft is
     *       never subject to this freeze.</li>
     * </ul>
     * The mutation runs on the managed entity and is flushed by the surrounding transaction.
     *
     * <p>An edit is not complete while the seating plan still says what the previous draft said
     * (issue #247, req 2.3), so the plan is brought to the new capacity and price in this very
     * transaction (see {@link #syncSeatingPlan}): an organizer raising the capacity gets the missing
     * seats as {@code FREE} seats of the default sector, one lowering it loses free seats, and a new
     * price is written to the event's sectors, which is where every seat of the plan reads its price
     * from. An event whose plan cannot follow the request - the seats already taken alone would not
     * fit the new capacity - is rejected with the same field-level 400 naming {@code capacity} as the
     * sold-ticket floor above, and because nothing is committed in a rolled back transaction, the
     * event row and the plan both stay as they were.
     */
    @Transactional
    Event updateEvent(AuthenticatedPrincipal principal, long id, EventUpdateRequest request) {
        Event event = findOwnedOrThrow(principal, id);
        statusGuard.requireEditAllowed(event);
        boolean published = event.getStatus() == EventStatus.PUBLISHED;
        if (!published) {
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), clock.getZone());
            if (request.startsAt() == null || !request.startsAt().isAfter(now)) {
                throw new EventValidationException("startsAt", "must be in the future");
            }
        }
        if (request.capacity() < event.getSoldTickets()) {
            throw new EventValidationException("capacity", "capacity " + request.capacity()
                    + " must not be below the " + event.getSoldTickets() + " tickets already sold");
        }
        if (published && event.getSoldTickets() > 0 && priceChanged(event.getPrice(), request.price())) {
            throw new EventPriceFrozenException("The price is frozen once tickets are reserved; event "
                    + id + " already sold " + event.getSoldTickets() + " tickets, so the price cannot be changed");
        }
        event.setName(request.name());
        if (request.description() != null) {
            event.setDescription(request.description());
        }
        event.setVenue(request.venue());
        event.setCity(request.city());
        event.setStartsAt(request.startsAt());
        event.setPrice(request.price());
        event.setAvailableTickets(request.capacity() - event.getSoldTickets());
        syncSeatingPlan(event, request.capacity(), request.price());
        log.info("Updated {} event {} of organizer {} to capacity {} sold {}",
                published ? "published" : "draft", id, principal.userId(),
                request.capacity(), event.getSoldTickets());
        return event;
    }

    /**
     * Brings the seating plan of {@code event} to the capacity and price the organizer just asked for
     * (issue #247, req 2.3), called from {@link #updateEvent} so it shares that write transaction: an
     * edit either rewrites event row and plan together or, when this method refuses the request,
     * neither.
     *
     * <ul>
     *   <li><b>price</b> - a {@link Seat} has no price column of its own; the seat map and a seat hold
     *       both read the price of the seat's sector, so writing the new price to the event's sectors
     *       is what makes every seat - existing ones and ones held after the edit - cost the new price.
     *       The sectors are managed entities and are flushed with the surrounding transaction.</li>
     *   <li><b>capacity up</b> - the missing seats are appended to the default sector (the one the plan
     *       was created with, see {@link DefaultSeatingPlan}) as {@code FREE} seats continuing the
     *       layout of the plan, so they land after the existing seats instead of colliding with them.</li>
     *   <li><b>capacity down</b> - only {@code FREE} seats are removed, the newest first, so a seat a
     *       customer holds or already bought always keeps its row. When the seats that are not free
     *       alone exceed the requested capacity the request is refused with a field-level 400 naming
     *       {@code capacity}: the plan cannot shrink that far without throwing a taken seat out.</li>
     * </ul>
     *
     * <p>An event without a seating plan - a seeded fixture or a row written before plans became part of
     * creation - keeps working on its counters alone, the same carve-off the shared ticket pool applies
     * (issue #238), so nothing is generated for it here.
     */
    private void syncSeatingPlan(Event event, int capacity, BigDecimal price) {
        long eventId = event.getId();
        List<Sector> sectors = sectorRepository.findByEventIdOrderByIdAsc(eventId);
        if (sectors.isEmpty()) {
            log.debug("Event {} has no seating plan; capacity {} and price {} reach its ticket pool only",
                    eventId, capacity, price);
            return;
        }
        Sector defaultSector = sectors.getFirst();
        for (Sector sector : sectors) {
            sector.setPrice(price);
        }
        int seats = Math.toIntExact(seatRepository.countByEventId(eventId));
        if (seats == capacity) {
            return;
        }
        if (seats < capacity) {
            int added = capacity - seats;
            seatRepository.saveAll(DefaultSeatingPlan.newSeats(eventId, defaultSector, seats, added));
            log.info("Added {} free seat(s) to sector {} of event {} so its plan matches capacity {}",
                    added, defaultSector.getId(), eventId, capacity);
            return;
        }
        long free = seatRepository.countByEventIdAndStatus(eventId, SeatStatus.FREE);
        long taken = seats - free;
        if (taken > capacity) {
            throw new EventValidationException("capacity", "capacity " + capacity + " would remove "
                    + (taken - capacity) + " of the " + taken + " seats already taken of event " + eventId
                    + "; only free seats can be removed");
        }
        int removed = seatRepository.deleteFreeSeatsOfEvent(eventId, seats - capacity);
        if (removed != seats - capacity) {
            throw new EventValidationException("capacity", "the seat plan of event " + eventId
                    + " changed while it was being resized; retry the edit");
        }
        log.info("Removed {} free seat(s) of event {} so its plan matches capacity {}", removed, eventId, capacity);
    }

    /**
     * True when {@code requested} differs from {@code current} in value, ignoring the scale, so an
     * unchanged price sent as {@code 149.99} vs a stored {@code 149.990} is still accepted. A missing
     * stored price counts as a change.
     */
    private static boolean priceChanged(BigDecimal current, BigDecimal requested) {
        return current == null || current.compareTo(requested) != 0;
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
     *
     * <p>Deleting it takes the seating plan with it (issue #228): a draft owns the default plan it
     * was created with (issue #175), and {@code Seat} and {@code Sector} carry plain {@code event_id}
     * FK columns without any JPA cascade, so the seats are bulk-deleted first, then the sectors, and
     * only then the event row - the order {@code fk_seats_sector}, {@code fk_seats_event} and
     * {@code fk_sectors_event} demand. All three run in this one transaction, so a draft is either
     * completely gone or, when any statement fails, untouched.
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
        int seats = seatRepository.deleteAllByEventId(id);
        int sectors = sectorRepository.deleteAllByEventId(id);
        eventRepository.delete(event);
        log.info("Deleted empty draft event {} of organizer {} together with its {} sector(s) and {} seat(s)",
                id, principal.userId(), sectors, seats);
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
     * First half of cancelling an event (issue #174, req 5.1-5.5): the owner-scoped lookup answers the
     * one 404 for a foreign, seeded or unknown id, the {@link EventStatusGuard} refuses a DRAFT and an
     * event that already took place with its 409, and only then is the event written to
     * {@link EventStatus#CANCELLED} with its reason and {@code cancellationPending = true}. That write
     * is committed by this transaction <em>before</em> the caller asks booking-service for anything,
     * which is what keeps a cancelled event out of the catalogue and out of reach of new reservations
     * even when the refund sweep afterwards fails (req 3.5).
     *
     * <p>An event that is already {@code CANCELLED} does not go through the guard: the endpoint is
     * idempotent, so a repeat is a retry rather than an illegal transition. The reason of the first
     * call is kept unless the caller supplies a different one, and the booking sweep is only asked
     * again while the cancellation is still pending (req 5.5) - whether that retry is needed is what
     * the returned {@link CancellationStage} says.
     *
     * <p>Writing {@code CANCELLED} and freeing every still-HELD seat of the event happen in this one
     * transaction (issue #226, req 1.3), so no active hold ever survives a cancellation: seats a
     * customer held just as the event went off sale are released here, in the same commit that hides
     * the event from the catalogue. Only HELD seats move - already-SOLD seats belong to completed
     * bookings and are freed by the refund sweep through the per-hold release, never by cancelling.
     * Those freed seats are also paid back to the ticket pool in this transaction, by exactly the number
     * of seats that moved (issue #238): the later sweep releases no seat of its own and so restores no
     * ticket, which is what keeps a cancellation and its refunds from counting the same seat twice.
     */
    @Transactional
    CancellationStage markCancelled(AuthenticatedPrincipal principal, long id, String reason) {
        Event event = findOwnedOrThrow(principal, id);
        if (event.getStatus() == EventStatus.CANCELLED) {
            if (reason != null && !reason.isBlank() && !reason.equals(event.getCancelReason())) {
                event.setCancelReason(reason);
            }
            return new CancellationStage(event, event.isCancellationPending());
        }
        statusGuard.requireCancelAllowed(event, clock);
        event.setStatus(EventStatus.CANCELLED);
        event.setCancelReason(reason);
        event.setCancellationPending(true);
        Event cancelled = eventRepository.saveAndFlush(event);
        int freedHolds = seatRepository.releaseHeldSeatsOfEvent(id);
        if (freedHolds > 0) {
            // the freed seats were taken out of the ticket pool by the hold or the quantity reservation
            // that held them, so the pool is paid back here, once: the refund sweep that follows frees
            // no seat of its own any more and therefore restores no ticket either (issue #238)
            eventRepository.increaseAvailableTickets(id, freedHolds);
            // the counters moved in a bulk statement that the managed entity knows nothing about, and the
            // session of this request outlives this transaction: without mirroring the new values onto the
            // entity, the next write to it - clearing cancellationPending in settleCancellation - would
            // flush the stale counters back over the ones just written
            cancelled.setSoldTickets(Math.max(0, cancelled.getSoldTickets() - freedHolds));
            cancelled.setAvailableTickets(cancelled.getAvailableTickets() + freedHolds);
        }
        log.info("Cancelled event {} of organizer {}; released {} still-held seat(s) and returned {} ticket(s) to "
                        + "the pool so no active hold survives the cancellation - refunds stay pending until booking "
                        + "service reports a complete sweep",
                id, principal.userId(), freedHolds, freedHolds);
        return new CancellationStage(cancelled, true);
    }

    /**
     * Second half of cancelling an event: clears {@code cancellationPending} once booking-service
     * reported a complete sweep, keeps it set while refunds are still outstanding so the owner sees
     * "refunds in progress" and the next call retries (req 5.5, N3).
     */
    @Transactional
    void settleCancellation(long id, boolean refundsPending) {
        Optional<Event> stored = eventRepository.findById(id);
        if (stored.isEmpty()) {
            log.warn("Event {} vanished before its cancellation could be settled; refunds of that event "
                    + "stay with whatever booking service did", id);
            return;
        }
        Event event = stored.get();
        event.setCancellationPending(refundsPending);
        eventRepository.saveAndFlush(event);
        log.info("Settled cancellation of event {}: refundsPending={}", id, refundsPending);
    }

    /**
     * What {@link #markCancelled} committed and what the caller has to do next.
     *
     * @param event               the cancelled event as it was committed
     * @param bookingCallRequired {@code true} for a fresh cancellation and for a repeat that is still
     *                            pending, {@code false} when the event was cancelled and refunded
     *                            earlier, so nothing has to be sent to booking-service at all
     */
    record CancellationStage(Event event, boolean bookingCallRequired) {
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
