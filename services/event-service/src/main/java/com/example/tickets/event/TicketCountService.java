package com.example.tickets.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

/**
 * Owns the ticket-count path of selling an event: the {@code POST /api/events/{id}/reservations} and
 * {@code POST /api/events/{id}/ticket-release} calls booking-service makes for a booking that names a
 * quantity instead of seat ids.
 *
 * <p>Counters and seats are <em>one</em> pool (issue #227): a ticket a seat hold takes already moved
 * {@code availableTickets} / {@code soldTickets}, and this path moves the seat rows of the plan it
 * reserves against. Both statements therefore run inside one transaction and every one of them is
 * guarded by its own row count (issue #238), which is what keeps {@code soldTickets + availableTickets
 * == capacity} true across the two paths instead of only within one of them:
 * <ul>
 *   <li>a reservation first moves the pool down through the conditional
 *       {@link EventRepository#decreaseAvailableTickets} update and then takes its seats out of the
 *       plan with {@link SeatRepository#claimFreeSeatsWithoutHold}; when the plan cannot seat every
 *       ticket the pool just sold, the transaction rolls back and the answer is the same sold-out 409
 *       as when the counters refused - no counter and no seat is left changed;</li>
 *   <li>a release gives back exactly the tickets whose seats it freed itself, so a repeated release -
 *       a retried refund, a release after the cancellation already freed the seats - matches no seat,
 *       frees nothing and restores nothing instead of inflating the pool a second time. This is the
 *       same one-reversal rule {@link SeatHoldService#releaseHold} follows for a seat hold.</li>
 * </ul>
 *
 * <p>An event without a seating plan is the one legacy case this path exists for: with no seat rows at
 * all its counters are the whole pool, so a reservation and its release work on the counters alone.
 */
@Service
class TicketCountService {

    private static final Logger log = LoggerFactory.getLogger(TicketCountService.class);

    private final EventRepository eventRepository;
    private final SeatRepository seatRepository;
    private final Clock clock;

    TicketCountService(EventRepository eventRepository, SeatRepository seatRepository, Clock clock) {
        this.eventRepository = eventRepository;
        this.seatRepository = seatRepository;
        this.clock = clock;
    }

    /**
     * Takes {@code tickets} out of the shared pool of {@code eventId} and onto the seats of its plan,
     * all of it in this one transaction. Only an event that is on sale - {@code PUBLISHED} and not yet
     * started, judged on {@link Event#reportedStatus(Clock)} exactly like {@link SeatHoldService} -
     * sells anything, so a {@code DRAFT}, {@code CANCELLED} or already started event is refused before
     * a counter or a seat moves.
     *
     * @throws EventNotFoundException      when no such event exists
     * @throws EventNotReservableException when the event is not on sale
     * @throws NotEnoughTicketsException   when the pool is too small for {@code tickets}, or when the
     *                                     pool says yes but the seating plan has fewer free seats left
     */
    @Transactional
    void reserveTickets(long eventId, int tickets) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
        if (event.reportedStatus(clock) != EventStatus.PUBLISHED) {
            log.info("Count reservation of {} ticket(s) for event {} rejected: reported status {} is not on sale",
                    tickets, eventId, event.reportedStatus(clock));
            throw new EventNotReservableException(eventId);
        }
        if (eventRepository.decreaseAvailableTickets(eventId, tickets) == 0) {
            log.info("Count reservation of {} ticket(s) for event {} rejected: only {} ticket(s) left in the pool",
                    tickets, eventId, event.getAvailableTickets());
            throw new NotEnoughTicketsException(tickets, event.getAvailableTickets());
        }
        int claimed = seatRepository.claimFreeSeatsWithoutHold(eventId, tickets);
        if (claimed == tickets) {
            log.info("Reserved {} ticket(s) of event {} and moved them onto {} seat(s) of its plan",
                    tickets, eventId, claimed);
            return;
        }
        if (!seatRepository.existsByEventId(eventId)) {
            log.info("Reserved {} ticket(s) of event {} on its counters: the event has no seating plan",
                    tickets, eventId);
            return;
        }
        log.info("Count reservation of {} ticket(s) for event {} rejected: the counters allowed it but only {}"
                + " free seat(s) of its plan were left, rolling back the ticket move as well", tickets, eventId, claimed);
        throw new NotEnoughTicketsException(tickets, claimed);
    }

    /**
     * Gives the tickets of a released count booking back to the shared pool of {@code eventId}. Works
     * for any known event, cancelled ones included, because a refund has to be able to return tickets
     * of an event that is off sale.
     *
     * <p>A plan-backed event gets back what this call frees: {@link
     * EventRepository#increaseAvailableTickets} moves {@code availableTickets} up and {@code
     * soldTickets} down by the number of seats that actually moved out of HELD, never by the requested
     * amount. A seat already FREE is somebody else's reversal - of a repeated release, of the
     * cancellation that freed every still-held seat - and crediting it again would sell the same seat
     * twice (issue #238). An event without a plan has no seat to free, so its requested amount is given
     * back outright.
     *
     * @throws EventNotFoundException when no such event exists
     */
    @Transactional
    void releaseTickets(long eventId, int tickets) {
        eventRepository.findById(eventId).orElseThrow(() -> new EventNotFoundException(eventId));
        int freed = seatRepository.releaseHeldSeatsWithoutHold(eventId, tickets);
        int restored = freed;
        if (freed > 0) {
            eventRepository.increaseAvailableTickets(eventId, freed);
        } else if (!seatRepository.existsByEventId(eventId)) {
            restored = tickets;
            eventRepository.increaseAvailableTickets(eventId, tickets);
        } else {
            log.info("Release of {} ticket(s) of event {} freed no seat of its plan and gives no ticket back:"
                    + " the pool was already paid for those seats by whoever freed them", tickets, eventId);
        }
        log.info("Released {} ticket(s) of event {}: {} seat(s) freed, {} ticket(s) returned to the pool",
                tickets, eventId, freed, restored);
    }
}
