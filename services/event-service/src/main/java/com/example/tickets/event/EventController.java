package com.example.tickets.event;

import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/events")
class EventController {

    private final EventRepository eventRepository;
    private final SeatRepository seatRepository;
    private final EventAvailabilityService availabilityService;

    EventController(EventRepository eventRepository,
                    SeatRepository seatRepository,
                    EventAvailabilityService availabilityService) {
        this.eventRepository = eventRepository;
        this.seatRepository = seatRepository;
        this.availabilityService = availabilityService;
    }

    @GetMapping
    List<EventResponse> listEvents() {
        List<Event> events = eventRepository.findAll();
        Map<Long, Integer> availability = availabilityService.availableTicketsFor(events);
        return events.stream()
                .map(event -> EventResponse.from(event, availability.get(event.getId())))
                .toList();
    }

    @GetMapping("/{id}")
    ResponseEntity<EventResponse> getEvent(@PathVariable long id) {
        Event event = eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        return ResponseEntity.ok(EventResponse.from(event, availabilityService.availableTickets(event)));
    }

    @PostMapping("/{id}/reservations")
    ResponseEntity<EventReservationResponse> reserveTickets(@PathVariable long id, @Valid @RequestBody EventReservationRequest request) {
        Event event = eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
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
    ResponseEntity<Void> releaseTickets(@PathVariable long id, @Valid @RequestBody TicketReleaseRequest request) {
        eventRepository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
        eventRepository.increaseAvailableTickets(id, request.tickets());
        releaseSeats(id, request.tickets());
        return ResponseEntity.noContent().build();
    }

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
