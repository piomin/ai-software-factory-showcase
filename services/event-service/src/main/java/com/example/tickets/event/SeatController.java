package com.example.tickets.event;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Seat level changes of an event, internal to the platform (#239). Seats are only ever changed
 * here, and always as an all-or-nothing set, so booking-service can hold, sell or release the seats
 * it picked without racing other callers for the same seat. The mapping lives outside
 * {@code /api/**} on purpose: the gateway declares no {@code /internal/**} route, so these calls
 * are unreachable for a browser token, and no public seat write exists.
 */
@RestController
@RequestMapping("/internal/events")
class SeatController {

    private final SeatHoldService seatHoldService;

    SeatController(SeatHoldService seatHoldService) {
        this.seatHoldService = seatHoldService;
    }

    @PostMapping("/{eventId}/seat-hold")
    @Operation(summary = "Hold seats of an event",
            description = "Internal call used by booking-service; no authentication. Every seat of the request moves "
                    + "FREE to HELD in one statement, or none does and the answer is 409 naming the seats that were "
                    + "not free. A held seat counts against the ticket pool straight away - availableTickets goes "
                    + "down and soldTickets goes up by the seat count - because seat holds and the quantity "
                    + "reservations of the reservations endpoint draw on the same pool, so a pool "
                    + "exhausted by either path refuses the other (issue #238).")
    ResponseEntity<SeatHoldResponse> holdSeats(@PathVariable long eventId,
                                               @Valid @RequestBody SeatHoldRequest request) {
        SeatHoldResponse hold = seatHoldService.holdSeats(eventId, request.seats());
        return ResponseEntity.status(HttpStatus.CREATED).body(hold);
    }

    @PostMapping("/{eventId}/seat-holds/{holdId}/release")
    @Operation(summary = "Release the seats of a hold",
            description = "Internal call used by booking-service. Frees every seat still carrying this hold "
                    + "reference, HELD or already SOLD by a payment, and gives exactly those freed seats back to the "
                    + "shared ticket pool. The hold reference is dropped, so a repeated release matches no seat and "
                    + "credits nothing a second time (issue #227, #238).")
    ResponseEntity<Void> releaseHold(@PathVariable long eventId, @PathVariable String holdId) {
        seatHoldService.releaseHold(eventId, holdId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{eventId}/seat-holds/{holdId}/sell")
    @Operation(summary = "Sell the seats of a hold",
            description = "Internal call used by booking-service after a payment succeeded. HELD becomes SOLD for "
                    + "every seat of the hold or for none of them. The ticket counters are deliberately left alone: "
                    + "the seats were already counted against the pool when they were held, and counting them again "
                    + "here would double-count them (issue #227).")
    ResponseEntity<Void> sellHold(@PathVariable long eventId, @PathVariable String holdId) {
        seatHoldService.sellHold(eventId, holdId);
        return ResponseEntity.noContent().build();
    }
}
