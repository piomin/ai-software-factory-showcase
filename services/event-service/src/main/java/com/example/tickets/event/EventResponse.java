package com.example.tickets.event;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record EventResponse(Long id,
                            String name,
                            String venue,
                            String city,
                            String description,
                            LocalDate date,
                            LocalDateTime startsAt,
                            EventStatus status,
                            int availableTickets,
                            BigDecimal price) {

    static EventResponse from(Event event, Clock clock, int availableTickets) {
        return new EventResponse(
                event.getId(),
                event.getName(),
                event.getVenue(),
                event.getCity(),
                event.getDescription(),
                event.getDate(),
                event.getStartsAt(),
                event.reportedStatus(clock),
                availableTickets,
                event.getPrice());
    }
}
