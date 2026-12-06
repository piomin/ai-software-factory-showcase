package com.example.tickets.event;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Seat level changes of an event. Seats are only ever changed here, and always as an all-or-nothing
 * set, so booking-service can hold, sell or release the seats it picked without racing other
 * callers for the same seat.
 */
@RestController
@RequestMapping("/api/events")
class SeatController {

    private final SeatHoldService seatHoldService;

    SeatController(SeatHoldService seatHoldService) {
        this.seatHoldService = seatHoldService;
    }

    @PostMapping("/{eventId}/seat-hold")
    ResponseEntity<SeatHoldResponse> holdSeats(@PathVariable long eventId,
                                               @Valid @RequestBody SeatHoldRequest request) {
        SeatHoldResponse hold = seatHoldService.holdSeats(eventId, request.seats());
        return ResponseEntity.status(HttpStatus.CREATED).body(hold);
    }

    @PostMapping("/{eventId}/seat-holds/{holdId}/release")
    ResponseEntity<Void> releaseHold(@PathVariable long eventId, @PathVariable String holdId) {
        seatHoldService.releaseHold(eventId, holdId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{eventId}/seat-holds/{holdId}/sell")
    ResponseEntity<Void> sellHold(@PathVariable long eventId, @PathVariable String holdId) {
        seatHoldService.sellHold(eventId, holdId);
        return ResponseEntity.noContent().build();
    }
}
