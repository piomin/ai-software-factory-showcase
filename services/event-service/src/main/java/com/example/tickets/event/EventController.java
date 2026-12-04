package com.example.tickets.event;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/events")
class EventController {

    private final EventRepository eventRepository;

    EventController(EventRepository eventRepository) {
        this.eventRepository = eventRepository;
    }

    @GetMapping
    List<EventResponse> listEvents() {
        return eventRepository.findAll().stream()
                .map(EventResponse::from)
                .toList();
    }

    @GetMapping("/{id}")
    ResponseEntity<EventResponse> getEvent(@PathVariable long id) {
        return eventRepository.findById(id)
                .map(event -> ResponseEntity.ok(EventResponse.from(event)))
                .orElseThrow(() -> new EventNotFoundException(id));
    }

    @PostMapping("/{id}/reservations")
    ResponseEntity<EventReservationResponse> reserveTickets(@PathVariable long id, @Valid @RequestBody EventReservationRequest request) {
        Event event = eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        int updated = eventRepository.decreaseAvailableTickets(id, request.tickets());
        if (updated == 0) {
            throw new NotEnoughTicketsException(request.tickets(), event.getAvailableTickets());
        }
        event = eventRepository.findById(id).orElseThrow(() -> new EventNotFoundException(id));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new EventReservationResponse(request.tickets(), event.getAvailableTickets()));
    }

    @PostMapping("/{id}/ticket-release")
    ResponseEntity<Void> releaseTickets(@PathVariable long id, @Valid @RequestBody TicketReleaseRequest request) {
        eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        eventRepository.increaseAvailableTickets(id, request.tickets());
        return ResponseEntity.noContent().build();
    }

    private int getAvailableTickets(long id) {
        return eventRepository.findById(id)
                .map(Event::getAvailableTickets)
                .orElse(0);
    }
}
