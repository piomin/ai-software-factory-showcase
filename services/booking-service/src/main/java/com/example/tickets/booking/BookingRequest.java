package com.example.tickets.booking;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Create-booking request body. The owner is no longer part of it (issue #135): the gateway
 * forwards the verified identity in {@code X-Customer-Id} / {@code X-Customer-Name}, so a
 * client-supplied name could only be spoofed.
 */
public record BookingRequest(@NotNull Long eventId,
                             @NotNull @Min(1) @Max(10) Integer tickets) {
}
