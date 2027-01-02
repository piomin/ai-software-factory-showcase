package com.example.tickets.booking;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Create-booking request body. The owner is no longer part of it (issue #135): the gateway
 * forwards the verified identity in {@code X-Customer-Id} / {@code X-Customer-Name}, so a
 * client-supplied name could only be spoofed.
 *
 * <p>A reservation is either for concrete seats (req 4.4) or for a plain ticket count
 * (assumption 5, kept for existing clients). Exactly one of the two has to be set; the
 * either-or rule itself is checked in the controller because Bean Validation has no built-in
 * constraint for it.
 */
public record BookingRequest(@NotNull Long eventId,

                             @Schema(description = "Number of tickets without seat selection; "
                                     + "mutually exclusive with seats, one of the two is required",
                                     nullable = true)
                             @Min(1) @Max(10) Integer tickets,

                             @Schema(description = "Ids of the seats to book, 1 to 10 of them; "
                                     + "mutually exclusive with tickets, one of the two is required",
                                     nullable = true)
                             @Size(min = 1, max = 10) List<@NotNull Long> seats) {
}
