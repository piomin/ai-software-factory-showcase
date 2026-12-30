package com.example.tickets.event;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal ticket-count entry point used by booking-service (#239). It is deliberately outside
 * {@code /api/**} and therefore not routed through the gateway: only services can reach it,
 * mirroring booking-service's {@code EventCancellationController}. The same reservation and release
 * semantics as before apply - only the path changed, from {@code /api/events/{id}/...} to
 * {@code /internal/events/{id}/...}.
 */
@RestController
@RequestMapping("/internal/events")
class InternalEventController {

    private final EventRepository eventRepository;
    private final TicketCountService ticketCountService;
    private final EventAvailabilityService availabilityService;

    InternalEventController(EventRepository eventRepository, TicketCountService ticketCountService,
                            EventAvailabilityService availabilityService) {
        this.eventRepository = eventRepository;
        this.ticketCountService = ticketCountService;
        this.availabilityService = availabilityService;
    }

    @PostMapping("/{id}/reservations")
    @Operation(summary = "Reserve tickets by quantity",
            description = "Internal reservation used by booking-service; no authentication. Only a published event "
                    + "that has not started yet is reservable. Quantity reservations and seat holds share one pool: "
                    + "the event's availableTickets / soldTickets and the FREE seats of its seating plan. A "
                    + "reservation therefore moves that many free seats to HELD in the same transaction it moves the "
                    + "counters, and a seat already held by somebody else's hold is never taken. When the pool is "
                    + "exhausted - by either path - the request is refused and neither a counter nor a seat changes.",
            responses = {
                    @ApiResponse(responseCode = "415", description = "Event is not reservable"),
                    @ApiResponse(responseCode = "409", description = "Not enough tickets left in the pool; nothing was "
                            + "reserved and no seat was held")
            })
    ResponseEntity<EventReservationResponse> reserveTickets(@PathVariable long id,
                                                            @Valid @RequestBody EventReservationRequest request) {
        ticketCountService.reserveTickets(id, request.tickets());
        Event reservedEvent = eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new EventReservationResponse(request.tickets(), availabilityService.availableTickets(reservedEvent)));
    }

    @PostMapping("/{id}/ticket-release")
    @Operation(summary = "Give reserved tickets back",
            description = "Internal release used by booking-service when a booking is cancelled; works for any "
                    + "known event, including cancelled ones, so refunds give the tickets back. Of an event with a "
                    + "seating plan only the seats this call frees are given back: a repeated release, or a release of "
                    + "seats the cancellation already freed, frees no seat and restores no ticket, so the shared pool "
                    + "of this path and the seat holds can never be inflated by a ticket counted twice (issue #238).")
    ResponseEntity<Void> releaseTickets(@PathVariable long id, @Valid @RequestBody TicketReleaseRequest request) {
        ticketCountService.releaseTickets(id, request.tickets());
        return ResponseEntity.noContent().build();
    }
}
