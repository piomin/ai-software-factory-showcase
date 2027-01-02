package com.example.tickets.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Owns every seat state change of an event: holding, releasing and selling. Each operation runs in
 * one transaction around a single bulk statement, so a set of seats is never half held or half
 * sold even when several callers race for the same seat.
 */
@Service
class SeatHoldService {

    private static final Logger log = LoggerFactory.getLogger(SeatHoldService.class);

    private final EventRepository eventRepository;
    private final SeatRepository seatRepository;
    private final SeatHoldRepository seatHoldRepository;
    private final Clock clock;

    SeatHoldService(EventRepository eventRepository, SeatRepository seatRepository,
                    SeatHoldRepository seatHoldRepository, Clock clock) {
        this.eventRepository = eventRepository;
        this.seatRepository = seatRepository;
        this.seatHoldRepository = seatHoldRepository;
        this.clock = clock;
    }

    /**
     * Holds the requested seats atomically: one bulk update turns FREE seats into HELD and the
     * affected row count has to match the request exactly, otherwise the transaction is rolled back
     * and the seats that made it fail are reported. Only an event that is on sale - {@code PUBLISHED}
     * and not yet started, judged on {@link Event#reportedStatus(Clock)} like {@link
     * EventController#reserveTickets} - can be held; a {@code DRAFT}, {@code CANCELLED} or already
     * started event is refused before any seat moves, so no seat is ever held for an event no
     * customer may book (issue #216, req 1.2).
     *
     * <p>A seat that is held counts as taken from the moment it is held, exactly like a ticket-count
     * reservation (issue #227): once every seat of the request moved, the very same transaction moves
     * the event's {@code availableTickets} down and {@code soldTickets} up by the seat count through
     * the conditional {@link EventRepository#decreaseAvailableTickets} update, so the counters a
     * price freeze, a capacity floor and a refund all key off stay correct. That update is guarded by
     * {@code availableTickets >= :seats}, so it can never oversell the pool: when it matches no row
     * the whole hold - seats included - rolls back.
     */
    @Transactional
    SeatHoldResponse holdSeats(long eventId, List<Long> seatIds) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
        if (event.reportedStatus(clock) != EventStatus.PUBLISHED) {
            log.info("Seat hold for event {} rejected: reported status {} is not on sale",
                    eventId, event.reportedStatus(clock));
            throw new EventNotReservableException(eventId);
        }
        rejectDuplicatedSeatIds(seatIds);
        rejectSeatsOfOtherEvents(eventId, seatIds);

        String holdId = UUID.randomUUID().toString();
        int held = seatRepository.holdFreeSeats(eventId, seatIds, holdId);
        if (held != seatIds.size()) {
            List<UnavailableSeat> unavailable = seatRepository.findSeatsMissedByHold(eventId, seatIds, holdId);
            log.info("Seat hold for event {} rejected: requested {}, updated {}, rolling back",
                    eventId, seatIds.size(), held);
            throw new SeatsUnavailableException(unavailable);
        }
        if (eventRepository.decreaseAvailableTickets(eventId, seatIds.size()) == 0) {
            log.info("Seat hold for event {} rejected: only {} tickets left in the pool for {} seats, rolling back",
                    eventId, event.getAvailableTickets(), seatIds.size());
            throw new NotEnoughTicketsException(seatIds.size(), event.getAvailableTickets());
        }

        seatHoldRepository.save(new SeatHold(holdId, eventId, LocalDateTime.now(clock)));
        List<SeatHoldSeatResponse> seats = seatRepository.findHeldSeatsOfHold(eventId, seatIds, holdId);
        BigDecimal totalAmount = seats.stream()
                .map(SeatHoldSeatResponse::price)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        log.info("Held {} seats of event {} under hold {}", seats.size(), eventId, holdId);
        return new SeatHoldResponse(holdId, seats, totalAmount);
    }

    /**
     * Frees the seats of a hold, whether they are still held or were already sold by a payment - the
     * hold reference stays on a sold seat, so cancelling a paid booking releases it back to FREE. A
     * hold that is already released simply changes no rows, so a repeated call answers the same way;
     * only a hold this service never issued is an error.
     *
     * <p>The ticket counters are given back for exactly the seats this call freed: {@link
     * EventRepository#increaseAvailableTickets} puts {@code availableTickets} up and {@code
     * soldTickets} down by the number of seats that actually moved out of HELD / SOLD, undoing the
     * atomic move {@link #holdSeats} made. Because a release clears the hold reference, a second
     * release matches zero seats, frees nothing and therefore restores the counters nothing - the
     * reversal happens exactly once (issue #227, N3), covering both an unpaid hold and a hold that
     * was sold before the refund.
     */
    @Transactional
    void releaseHold(long eventId, String holdId) {
        requireHold(eventId, holdId);
        int released = seatRepository.releaseSeatsOfHold(eventId, holdId);
        if (released > 0) {
            eventRepository.increaseAvailableTickets(eventId, released);
        }
        log.info("Released hold {} of event {}: {} seats freed, {} tickets returned to the pool",
                holdId, eventId, released, released);
    }

    /**
     * Turns the HELD seats of a hold into SOLD, again only when every seat of the hold moves, so a
     * seat can never be sold twice and a half-sold hold never survives the transaction.
     *
     * <p>Before any seat moves the event is re-read inside this transaction and has to be on sale -
     * {@code PUBLISHED} and not yet started, judged on {@link Event#reportedStatus(Clock)} exactly like
     * {@link #holdSeats}. A hold created in the same moment as the event was cancelled must not stay
     * sellable, so a {@code CANCELLED} or finished event refuses the sale with a 409 rather than let a
     * seat of an event no customer may book turn SOLD (issue #226, req 1.3).
     * <p>The ticket counters are deliberately not touched here: a seat already counted itself against
     * {@code soldTickets} / {@code availableTickets} when it was held (see {@link #holdSeats}), so a
     * payment only flips its status and must not count it a second time.
     */
    @Transactional
    void sellHold(long eventId, String holdId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
        EventStatus sellableStatus = event.reportedStatus(clock);
        if (sellableStatus != EventStatus.PUBLISHED) {
            log.info("Selling hold {} of event {} rejected: reported status {} is not on sale",
                    holdId, eventId, sellableStatus);
            throw new SeatHoldNotSellableException("Seat hold " + holdId
                    + " cannot be sold: event " + eventId + " reports " + sellableStatus + ", only a PUBLISHED event can be sold");
        }
        requireHold(eventId, holdId);
        long seatsOfHold = seatRepository.countByEventIdAndHoldReference(eventId, holdId);
        int sold = seatRepository.sellHeldSeatsOfHold(eventId, holdId);
        if (sold != seatsOfHold) {
            log.info("Selling hold {} of event {} rejected: {} seats carry the hold, {} of them are HELD",
                    holdId, eventId, seatsOfHold, sold);
            throw new SeatHoldNotSellableException(holdId, seatsOfHold, sold);
        }
        log.info("Sold hold {} of event {}: {} seats", holdId, eventId, sold);
    }

    private void requireHold(long eventId, String holdId) {
        seatHoldRepository.findById(holdId)
                .filter(hold -> hold.getEventId().equals(eventId))
                .orElseThrow(() -> new SeatHoldNotFoundException(holdId));
    }

    private void rejectDuplicatedSeatIds(List<Long> seatIds) {
        Set<Long> seen = new LinkedHashSet<>();
        List<Long> duplicates = new ArrayList<>();
        for (Long seatId : seatIds) {
            if (!seen.add(seatId)) {
                duplicates.add(seatId);
            }
        }
        if (!duplicates.isEmpty()) {
            throw new InvalidSeatHoldRequestException("Seat ids may only be requested once: " + duplicates);
        }
    }

    private void rejectSeatsOfOtherEvents(long eventId, List<Long> seatIds) {
        Map<Long, Long> eventsBySeat = seatRepository.findByIdIn(seatIds).stream()
                .collect(Collectors.toMap(Seat::getId, Seat::getEventId));
        List<Long> unknown = seatIds.stream().filter(seatId -> !eventsBySeat.containsKey(seatId)).toList();
        if (!unknown.isEmpty()) {
            throw new InvalidSeatHoldRequestException("Seats do not exist: " + unknown);
        }
        List<Long> foreign = seatIds.stream()
                .filter(seatId -> !eventsBySeat.get(seatId).equals(eventId))
                .toList();
        if (!foreign.isEmpty()) {
            throw new InvalidSeatHoldRequestException("Seats belong to another event than " + eventId + ": " + foreign);
        }
    }
}
