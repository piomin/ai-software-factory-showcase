package com.example.tickets.event;

import java.math.BigDecimal;
import java.time.LocalDate;

public record EventResponse(Long id,
                            String name,
                            String venue,
                            LocalDate date,
                            int availableTickets,
                            BigDecimal price) {

    static EventResponse from(Event event, int availableTickets) {
        return new EventResponse(
                event.getId(),
                event.getName(),
                event.getVenue(),
                event.getDate(),
                availableTickets,
                event.getPrice());
    }
}
