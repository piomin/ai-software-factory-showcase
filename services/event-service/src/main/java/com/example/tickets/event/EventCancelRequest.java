package com.example.tickets.event;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/events/{id}/cancel} (issue #174, req 5.1). The organizer has to say why the
 * event is called off: the reason is stored with the event, shown to its owner on every later read and
 * required on every call, so even the retry of a half-finished cancellation carries a reason. 500
 * characters is the width of the stored column, so a longer text is refused as a bad request instead of
 * being truncated.
 */
public record EventCancelRequest(@NotBlank @Size(max = 500) String reason) {
}
