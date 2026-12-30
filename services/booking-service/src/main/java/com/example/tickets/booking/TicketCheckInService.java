package com.example.tickets.booking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.ZoneOffset;

/**
 * Organizer check-in of a ticket (#248, req 5.1-5.5, assumption 4). The caller is always the
 * verified ORGANIZER (resolved by {@link AuthenticatedPrincipalArgumentResolver}); before any ticket
 * is looked at, the addressed event is verified through event-service alone (N3):
 * {@link EventServiceClient#getManagedEvent} answers 404 for an unknown id and for an event the
 * caller does not own alike, and a non-PUBLISHED event is refused with {@link
 * EventNotPublishedException}. If event-service cannot answer, the call becomes 503 and no ticket
 * is touched (N6) - the event check is the first thing that happens.
 *
 * <p>Then the code is resolved to this event's ticket by a scalar query, so an unknown code and a
 * code of another event raise the identical {@link TicketNotFoundException} (req 5.5); a code whose
 * event the caller does not own never reaches the ticket lookup at all and stays hidden behind the
 * event-level 404, so no answer ever reveals that such a ticket exists (N5).
 *
 * <p>State transition (N2): the transaction pessimistically locks the ticket's booking row with
 * {@link BookingRepository#findByIdForUpdate(long)} - the very lock {@link BookingService} uses for
 * cancel and expiry sweep - so a check-in and a cancel of the same booking serialize and whichever
 * commits second observes the first one's ticket state. The {@link Ticket} entity is loaded only
 * <em>after</em> the lock is held (the pre-lock lookup is a scalar projection on purpose), so this
 * transaction can never see a ticket state that a concurrent cancel has already committed over.
 * Inside the lock: VALID flips to USED with the UTC check-in time and the checking organizer, the
 * answer carries guest name and seat (req 5.3); an already USED ticket is a 409 naming the first
 * check-in time and a VOID one a 409 with its own message (req 5.4). The lock is also what makes
 * two parallel scans of the same code resolve to exactly one success (N1).
 *
 * <p>Check-in window (req 5.2, assumption 4): event starts are stored Warsaw-local without an
 * offset while this service's clock is UTC, so the window is computed by placing {@code startsAt}
 * in Europe/Warsaw and comparing with the current instant read in the same zone - boundaries shift
 * with the Warsaw DST changes, never with the UTC calendar. The offsets are configurable
 * ({@link CheckInProperties}); the window bounds are inclusive.
 */
@Service
class TicketCheckInService {

    static final ZoneId EVENT_HOME_ZONE = ZoneId.of("Europe/Warsaw");

    private static final Logger log = LoggerFactory.getLogger(TicketCheckInService.class);

    private final EventServiceClient eventServiceClient;
    private final TicketRepository ticketRepository;
    private final BookingRepository bookingRepository;
    private final CheckInProperties window;
    private final Clock clock;

    TicketCheckInService(EventServiceClient eventServiceClient, TicketRepository ticketRepository,
                         BookingRepository bookingRepository, CheckInProperties window, Clock clock) {
        this.eventServiceClient = eventServiceClient;
        this.ticketRepository = ticketRepository;
        this.bookingRepository = bookingRepository;
        this.window = window;
        this.clock = clock;
    }

    @Transactional
    CheckInResponse checkIn(long eventId, String code, AuthenticatedPrincipal organizer) {
        OrganizerEventDetails event = eventServiceClient.getManagedEvent(eventId, organizer.userId(), organizer.role());
        if (event == null) {
            throw new EventNotFoundException(eventId);
        }
        if (!"PUBLISHED".equals(event.status())) {
            throw new EventNotPublishedException();
        }

        // N5: the code is a door credential - it is never logged, not even masked, only ids below.
        long bookingId = ticketRepository.findBookingIdByCodeAndEventId(code, eventId)
                .orElseThrow(TicketNotFoundException::new);
        bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(TicketNotFoundException::new);
        // Fresh load under the booking lock - this is the first Ticket read of the transaction,
        // so it cannot carry a state a concurrent cancel committed before the lock was taken.
        Ticket ticket = ticketRepository.findByCode(code).orElseThrow(TicketNotFoundException::new);

        requireInsideWindow(event.startsAt());

        switch (ticket.getStatus()) {
            case VALID -> {
                ticket.setStatus(TicketStatus.USED);
                ticket.setCheckedInAt(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
                ticket.setCheckedInBy(organizer.userId());
                log.info("Checked in ticket {} of booking {} for event {} by organizer {}",
                        ticket.getId(), bookingId, eventId, organizer.userId());
                return CheckInResponse.of(ticket);
            }
            case USED -> {
                log.info("Second check-in of ticket {} of event {} refused; first was at {} UTC",
                        ticket.getId(), eventId, ticket.getCheckedInAt());
                throw new TicketAlreadyCheckedInException(ticket.getCheckedInAt());
            }
            case VOID -> {
                log.info("Check-in of voided ticket {} of event {} refused", ticket.getId(), eventId);
                throw new TicketVoidedException();
            }
        }
        throw new IllegalStateException("unknown ticket status: " + ticket.getStatus());
    }

    /**
     * Window test in Europe/Warsaw (assumption 4): both bounds are the event start expressed in that
     * zone shifted by the configured durations, compared against the current instant seen in the
     * same zone, so a UTC-only reading of {@code startsAt} (the obvious mistake) cannot sneak in.
     */
    private void requireInsideWindow(LocalDateTime startsAt) {
        if (startsAt == null) {
            throw new CheckInWindowException("the check-in window is unknown for an event without a start");
        }
        ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), EVENT_HOME_ZONE);
        ZonedDateTime opens = startsAt.atZone(EVENT_HOME_ZONE).minus(window.opensBeforeStart());
        ZonedDateTime closes = startsAt.atZone(EVENT_HOME_ZONE).plus(window.closesAfterStart());
        if (now.isBefore(opens)) {
            throw new CheckInWindowException("the check-in window for this event is not open yet");
        }
        if (now.isAfter(closes)) {
            throw new CheckInWindowException("the check-in window for this event has closed");
        }
    }
}
