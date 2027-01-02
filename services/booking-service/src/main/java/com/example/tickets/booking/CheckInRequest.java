package com.example.tickets.booking;

import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code POST /api/events/{eventId}/check-in} (#248, req 5.1, N5). The ticket code travels
 * in the body only - never in a URL, so it stays out of access logs - and is never echoed back or
 * logged in full.
 */
public record CheckInRequest(@NotBlank String code) {
}
