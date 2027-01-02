package com.example.tickets.booking;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal entry point used by event-service when an event is finished (req 5.2-5.5, N2). It is
 * deliberately outside {@code /api/**} and therefore not routed through the gateway: only services
 * can reach it, and no identity header is read or trusted - the caller acts for the event, not for
 * an end user.
 */
@RestController
@RequestMapping("/internal/reservations")
class EventCancellationController {

    private final EventCancellationService eventCancellationService;

    EventCancellationController(EventCancellationService eventCancellationService) {
        this.eventCancellationService = eventCancellationService;
    }

    @Operation(summary = "Cancel and refund every reservation of an event",
            description = "Internal service-to-service call: releases the tickets of PENDING_PAYMENT reservations, "
                    + "refunds and releases those of CONFIRMED ones, and leaves EXPIRED and CANCELLED ones untouched. "
                    + "Idempotent, so calling it again only settles what is still outstanding. Always 200 - "
                    + "complete=false means at least one booking could not be processed and the call should be retried.")
    @PostMapping("/cancel-event/{eventId}")
    ResponseEntity<EventCancellationSummary> cancelEvent(@PathVariable long eventId) {
        return ResponseEntity.ok(eventCancellationService.cancelEvent(eventId));
    }
}
