package com.example.tickets.booking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Ticket counters and roster of one event for its organizer (#251, req 5.6, N4, N5). Same ownership
 * rule as the check-in door (#248, N3): the event is verified through event-service alone via
 * {@link EventServiceClient#getManagedEvent} before any ticket is read - an unknown id, an event of
 * another organizer and a refused role there all answer the same event 404, so this endpoint cannot
 * be used to probe which events exist or hold tickets. Unlike the check-in, the event does not have
 * to be PUBLISHED: the roster is useful (and harmless to its owner) in any state.
 *
 * <p>Counters (5.6): VOID tickets are excluded from every count - {@code issued} counts VALID +
 * USED, {@code checkedIn} counts USED and {@code remaining} counts VALID only, so a voided ticket
 * neither counts as issued nor shows up as still admissible. The row list keeps the VOID rows with
 * their status so the organizer sees the whole roster.
 *
 * <p>N5: the ticket code is a door credential and this answer is a list an organizer might leave on
 * screen - no row carries a code, not even a masked fragment; only guest name, seat, status and the
 * check-in time are exposed. Logs carry ids only, never codes or names.
 */
@Service
class OrganizerTicketService {

    private static final Logger log = LoggerFactory.getLogger(OrganizerTicketService.class);

    private final EventServiceClient eventServiceClient;
    private final TicketRepository ticketRepository;

    OrganizerTicketService(EventServiceClient eventServiceClient, TicketRepository ticketRepository) {
        this.eventServiceClient = eventServiceClient;
        this.ticketRepository = ticketRepository;
    }

    @Transactional(readOnly = true)
    OrganizerTicketListResponse ticketList(long eventId, AuthenticatedPrincipal organizer) {
        if (eventServiceClient.getManagedEvent(eventId, organizer.userId(), organizer.role()) == null) {
            throw new EventNotFoundException(eventId);
        }
        long valid = ticketRepository.countByEventIdAndStatus(eventId, TicketStatus.VALID);
        long used = ticketRepository.countByEventIdAndStatus(eventId, TicketStatus.USED);
        // 5.6: VOID is counted nowhere, so it is simply never asked for.
        long issued = valid + used;
        List<OrganizerTicketItemResponse> tickets = ticketRepository.findByEventIdOrderByIdAsc(eventId)
                .stream()
                .map(OrganizerTicketItemResponse::of)
                .toList();
        log.info("Organizer {} listed the {} tickets of event {} ({} checked in, {} remaining)",
                organizer.userId(), issued, eventId, used, valid);
        return new OrganizerTicketListResponse(issued, used, valid, tickets);
    }
}
