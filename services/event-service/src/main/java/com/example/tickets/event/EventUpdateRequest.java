package com.example.tickets.event;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Body of {@code PUT /api/events/{id}/management} (issue #168, req 4.4). Every editable field of a
 * draft is carried here - name, description, venue, city, startsAt, price and capacity - each with
 * the same constraint as on {@link EventCreateRequest}, so an edit can never be looser than the
 * creation it revises. {@code startsAt} still has to lie in the future, which {@link EventService}
 * checks against the injected {@link java.time.Clock}, and the new capacity has to cover the tickets
 * already sold. Neither {@code id} nor {@code ownerId} is part of the contract: the event to change
 * comes from the path and the caller from the gateway identity, so a forced owner in the body is
 * simply unknown to this record.
 */
public record EventUpdateRequest(@NotBlank @Size(max = 200) String name,
                                 @Size(max = 4000) String description,
                                 @NotBlank String venue,
                                 @NotBlank String city,
                                 @NotNull LocalDateTime startsAt,
                                 @NotNull @DecimalMin("0.00") BigDecimal price,
                                 @NotNull @Min(1) Integer capacity) {
}
