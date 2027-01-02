package com.example.tickets.event;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Derives event availability from the seat model: the number of available tickets
 * is the number of FREE seats. Events without a seating plan (no seat rows) fall
 * back to the legacy {@link Event#getAvailableTickets()} counter so seeded data and
 * quantity-only events keep rendering.
 */
@Service
class EventAvailabilityService {

    private final SeatRepository seatRepository;

    EventAvailabilityService(SeatRepository seatRepository) {
        this.seatRepository = seatRepository;
    }

    @Transactional(readOnly = true)
    public int availableTickets(Event event) {
        return seatRepository.countAvailabilityByEventId(event.getId(), SeatStatus.FREE)
                .map(SeatAvailability::freeSeats)
                .map(Long::intValue)
                .orElseGet(event::getAvailableTickets);
    }

    @Transactional(readOnly = true)
    public Map<Long, Integer> availableTicketsFor(List<Event> events) {
        Map<Long, Integer> availability = new HashMap<>();
        if (events.isEmpty()) {
            return availability;
        }
        List<Long> eventIds = events.stream().map(Event::getId).toList();
        Map<Long, Long> freeSeatsByEvent = new HashMap<>();
        for (SeatAvailability counts : seatRepository.countAvailabilityByEventIds(eventIds, SeatStatus.FREE)) {
            freeSeatsByEvent.put(counts.eventId(), counts.freeSeats());
        }
        for (Event event : events) {
            Long freeSeats = freeSeatsByEvent.get(event.getId());
            availability.put(event.getId(),
                    freeSeats != null ? freeSeats.intValue() : event.getAvailableTickets());
        }
        return availability;
    }
}
