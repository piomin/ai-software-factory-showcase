package com.example.tickets.event;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Row of the organizer's own event list returned by {@code GET /api/events/mine} (issue #158). It
 * carries every status (drafts included) and both ticket counters read straight from the persisted
 * columns - not the seat-derived public availability - so {@code capacity = availableTickets +
 * soldTickets} always holds for the organizer's own view.
 */
public record OwnerEventResponse(Long id,
                                 String name,
                                 String status,
                                 LocalDateTime startsAt,
                                 String venue,
                                 String city,
                                 BigDecimal price,
                                 int capacity,
                                 int availableTickets,
                                 int soldTickets,
                                 String cancelReason,
                                 boolean cancellationPending) {

    static OwnerEventResponse from(Event event) {
        return new OwnerEventResponse(
                event.getId(),
                event.getName(),
                event.getStatus() == null ? null : event.getStatus().name(),
                event.getStartsAt(),
                event.getVenue(),
                event.getCity(),
                event.getPrice(),
                event.getAvailableTickets() + event.getSoldTickets(),
                event.getAvailableTickets(),
                event.getSoldTickets(),
                event.getCancelReason(),
                event.isCancellationPending());
    }
}
