package com.example.tickets.event;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Management view of an event returned to its organizer (issue #149). Unlike the public
 * {@link EventResponse} it exposes the lifecycle fields - status, owner and the cancellation flag -
 * and the ticket capacity. The JPA entity itself is never serialized.
 */
public record EventManagementResponse(Long id,
                                      String name,
                                      String description,
                                      String venue,
                                      String city,
                                      LocalDateTime startsAt,
                                      BigDecimal price,
                                      int availableTickets,
                                      String status,
                                      Long ownerId,
                                      boolean cancellationPending) {

    static EventManagementResponse from(Event event) {
        return new EventManagementResponse(
                event.getId(),
                event.getName(),
                event.getDescription(),
                event.getVenue(),
                event.getCity(),
                event.getStartsAt(),
                event.getPrice(),
                event.getAvailableTickets(),
                event.getStatus() == null ? null : event.getStatus().name(),
                event.getOwnerId(),
                event.isCancellationPending());
    }
}
