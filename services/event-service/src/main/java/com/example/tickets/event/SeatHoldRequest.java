package com.example.tickets.event;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Seats of one event that a caller wants to hold, between 1 and 10 ids. Duplicated ids are
 * rejected by {@link SeatHoldService} because Bean Validation has no built-in rule for them.
 */
public record SeatHoldRequest(
        @NotEmpty @Size(max = 10) List<@NotNull Long> seats) {
}
