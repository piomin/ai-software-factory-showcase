package com.example.tickets.event;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/events")
class EventController {

    private final EventRepository eventRepository;
    private final Clock clock;
    private final SectorRepository sectorRepository;
    private final SeatRepository seatRepository;
    private final EventAvailabilityService availabilityService;

    EventController(EventRepository eventRepository, Clock clock, SectorRepository sectorRepository,
                    SeatRepository seatRepository, EventAvailabilityService availabilityService) {
        this.eventRepository = eventRepository;
        this.clock = clock;
        this.sectorRepository = sectorRepository;
        this.seatRepository = seatRepository;
        this.availabilityService = availabilityService;
    }

    @GetMapping
    @Operation(description = "Public event list: only PUBLISHED and FINISHED rows are returned, DRAFT and CANCELLED are "
            + "filtered out by the query. A PUBLISHED event that has already started is reported as FINISHED. "
            + "Available tickets are derived from the free seats of the event.")
    List<EventResponse> listEvents() {
        List<Event> events = eventRepository.findPublicEvents();
        Map<Long, Integer> availability = availabilityService.availableTicketsFor(events);
        return events.stream()
                .map(event -> EventResponse.from(event, clock, availability.get(event.getId())))
                .toList();
    }

    @GetMapping("/{id}")
    @Operation(description = "Public event details: a DRAFT or CANCELLED event is answered with the same 404 Problem "
            + "Detail as an unknown id, so it cannot be told apart from a missing one. Available tickets are derived "
            + "from the free seats of the event.")
    ResponseEntity<EventResponse> getEvent(@PathVariable long id) {
        return eventRepository.findPublicById(id)
                .map(event -> ResponseEntity.ok(
                        EventResponse.from(event, clock, availabilityService.availableTickets(event))))
                .orElseThrow(() -> new EventNotFoundException(id));
    }

    @GetMapping("/{id}/seats")
    @Operation(summary = "Get the seating plan of a public event",
            description = "Returns the whole plan - every sector, row and seat with its status - in a single "
                    + "response of up to 2000 seats (no pagination). Public like the event details: the plan of a "
                    + "DRAFT or CANCELLED event is answered with the same 404 Problem Detail as an unknown id, so it "
                    + "cannot be told apart from a missing one.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Seating plan of the event, served for a "
                            + "PUBLISHED event (or one already FINISHED)",
                            content = @Content(schema = @Schema(implementation = SeatMapResponse.class))),
                    @ApiResponse(responseCode = "404", description = "Event not found - a DRAFT or CANCELLED event "
                            + "is reported exactly like a missing one",
                            content = @Content(mediaType = "application/problem+json"))
            })
    SeatMapResponse getSeatMap(@PathVariable long id) {
        eventRepository.findPublicById(id).orElseThrow(() -> new EventNotFoundException(id));
        List<Sector> sectors = sectorRepository.findByEventId(id);
        Map<Long, Sector> sectorsById = sectors.stream()
                .collect(Collectors.toMap(Sector::getId, Function.identity()));
        List<SeatMapSectorResponse> sectorResponses = sectors.stream()
                .map(SeatMapSectorResponse::from)
                .toList();
        List<SeatMapSeatResponse> seatResponses = seatRepository.findByEventId(id).stream()
                .map(seat -> SeatMapSeatResponse.from(seat, sectorsById.get(seat.getSectorId())))
                .toList();
        return new SeatMapResponse(id, sectorResponses, seatResponses);
    }

}
