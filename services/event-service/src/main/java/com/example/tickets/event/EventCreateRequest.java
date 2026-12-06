package com.example.tickets.event;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Body of {@code POST /api/events} (issue #149, req 3.2). The caller is never taken from the body:
 * the owner of the new event is the identity forwarded by the gateway, so any {@code ownerId} or
 * {@code id} a client sends is simply not part of this contract. {@code startsAt} has to be in the
 * future, which is checked in {@link EventService} against the injected {@link java.time.Clock}.
 */
public record EventCreateRequest(@NotBlank @Size(max = 200) String name,
                                 @Size(max = 4000) String description,
                                 @NotBlank String venue,
                                 @NotBlank String city,
                                 @NotNull LocalDateTime startsAt,
                                 @NotNull @DecimalMin("0.00") BigDecimal price,
                                 @NotNull @Min(1) Integer capacity) {
}
