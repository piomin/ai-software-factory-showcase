package com.example.tickets.event;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Management view of an event returned to its organizer (issue #149). Unlike the public
 * {@link EventResponse} it exposes the lifecycle fields - status, owner, the cancellation flag and
 * reason - and the ticket counters. The capacity is derived as {@code availableTickets +
 * soldTickets} from the persisted columns, never from the seat-derived public availability, so the
 * organizer always sees the pool they created. The JPA entity itself is never serialized.
 */
public record EventManagementResponse(Long id,
                                      String name,
                                      String description,
                                      String venue,
                                      String city,
                                      LocalDateTime startsAt,
                                      BigDecimal price,
                                      int capacity,
                                      int availableTickets,
                                      int soldTickets,
                                      String status,
                                      Long ownerId,
                                      String cancelReason,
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
                event.getAvailableTickets() + event.getSoldTickets(),
                event.getAvailableTickets(),
                event.getSoldTickets(),
                event.getStatus() == null ? null : event.getStatus().name(),
                event.getOwnerId(),
                event.getCancelReason(),
                event.isCancellationPending());
    }
}
