package com.example.tickets.event;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.List;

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
    private final Clock clock;
    private final SeatRepository seatRepository;
    private final EventAvailabilityService availabilityService;

    InternalEventController(EventRepository eventRepository, Clock clock, SeatRepository seatRepository,
                            EventAvailabilityService availabilityService) {
        this.eventRepository = eventRepository;
        this.clock = clock;
        this.seatRepository = seatRepository;
        this.availabilityService = availabilityService;
    }

    @PostMapping("/{id}/reservations")
    @Operation(description = "Internal reservation used by booking-service; no authentication. Only a published event "
            + "that has not started yet is reservable.",
            responses = @ApiResponse(responseCode = "415", description = "Event is not reservable"))
    ResponseEntity<EventReservationResponse> reserveTickets(@PathVariable long id,
                                                            @Valid @RequestBody EventReservationRequest request) {
        Event event = eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        if (event.reportedStatus(clock) != EventStatus.PUBLISHED) {
            throw new EventNotReservableException(id);
        }
        int updated = eventRepository.decreaseAvailableTickets(id, request.tickets());
        if (updated == 0) {
            throw new NotEnoughTicketsException(request.tickets(), event.getAvailableTickets());
        }
        holdSeats(id, request.tickets());
        Event updatedEvent = eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new EventReservationResponse(request.tickets(), availabilityService.availableTickets(updatedEvent)));
    }

    @PostMapping("/{id}/ticket-release")
    @Operation(description = "Internal release used by booking-service when a booking is cancelled; works for any "
            + "known event, including cancelled ones, so refunds give the tickets back.")
    ResponseEntity<Void> releaseTickets(@PathVariable long id, @Valid @RequestBody TicketReleaseRequest request) {
        eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        eventRepository.increaseAvailableTickets(id, request.tickets());
        releaseSeats(id, request.tickets());
        return ResponseEntity.noContent().build();
    }

    /**
     * Moves free seats to HELD so the seat-derived availability of issue #133 follows the legacy
     * reservation path used by booking-service. Seats that already carry a hold reference of
     * issue #131 are skipped, so the atomic hold endpoints keep ownership of their own seats.
     */
    private void holdSeats(long eventId, int tickets) {
        List<Long> seatIds = seatRepository.findIdsByEventIdAndStatusWithoutHold(
                eventId, SeatStatus.FREE, PageRequest.of(0, tickets));
        if (!seatIds.isEmpty()) {
            seatRepository.updateStatusByIds(seatIds, SeatStatus.HELD);
        }
    }

    private void releaseSeats(long eventId, int tickets) {
        List<Long> seatIds = seatRepository.findIdsByEventIdAndStatusWithoutHold(
                eventId, SeatStatus.HELD, PageRequest.of(0, tickets));
        if (!seatIds.isEmpty()) {
            seatRepository.updateStatusByIds(seatIds, SeatStatus.FREE);
        }
    }
}
