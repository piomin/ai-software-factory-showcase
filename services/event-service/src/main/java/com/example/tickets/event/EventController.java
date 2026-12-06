package com.example.tickets.event;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.util.List;

@RestController
@RequestMapping("/api/events")
class EventController {

    private final EventRepository eventRepository;
    private final Clock clock;

    EventController(EventRepository eventRepository, Clock clock) {
        this.eventRepository = eventRepository;
        this.clock = clock;
    }

    @GetMapping
    @Operation(description = "Public event list: only PUBLISHED and FINISHED rows are returned, DRAFT and CANCELLED are "
            + "filtered out by the query. A PUBLISHED event that has already started is reported as FINISHED.")
    List<EventResponse> listEvents() {
        return eventRepository.findPublicEvents().stream()
                .map(event -> EventResponse.from(event, clock))
                .toList();
    }

    @GetMapping("/{id}")
    @Operation(description = "Public event details: a DRAFT or CANCELLED event is answered with the same 404 Problem "
            + "Detail as an unknown id, so it cannot be told apart from a missing one.")
    ResponseEntity<EventResponse> getEvent(@PathVariable long id) {
        return eventRepository.findPublicById(id)
                .map(event -> ResponseEntity.ok(EventResponse.from(event, clock)))
                .orElseThrow(() -> new EventNotFoundException(id));
    }

    @PostMapping("/{id}/reservations")
    @Operation(description = "Internal reservation used by booking-service; no authentication. Only a published event "
            + "that has not started yet is reservable.",
            responses = @ApiResponse(responseCode = "415", description = "Event is not reservable"))
    ResponseEntity<EventReservationResponse> reserveTickets(@PathVariable long id, @Valid @RequestBody EventReservationRequest request) {
        Event event = eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        if (event.reportedStatus(clock) != EventStatus.PUBLISHED) {
            throw new EventNotReservableException(id);
        }
        int updated = eventRepository.decreaseAvailableTickets(id, request.tickets());
        if (updated == 0) {
            throw new NotEnoughTicketsException(request.tickets(), event.getAvailableTickets());
        }
        Event updatedEvent = eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new EventReservationResponse(request.tickets(), updatedEvent.getAvailableTickets()));
    }

    @PostMapping("/{id}/ticket-release")
    @Operation(description = "Internal release used by booking-service when a booking is cancelled; works for any "
            + "known event, including cancelled ones, so refunds give the tickets back.")
    ResponseEntity<Void> releaseTickets(@PathVariable long id, @Valid @RequestBody TicketReleaseRequest request) {
        eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        eventRepository.increaseAvailableTickets(id, request.tickets());
        return ResponseEntity.noContent().build();
    }
}
