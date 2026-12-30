package com.example.tickets.booking;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Organizer-facing check-in endpoint of booking-service (#248). The gateway routes exactly this
 * path of {@code /api/events/**} here and only ever forwards it for a verified ORGANIZER token;
 * inside the service {@link AuthenticatedPrincipalArgumentResolver} re-checks the identity headers,
 * so a call that bypasses the gateway still needs a verified caller. The ticket code travels in the
 * request body only and is never echoed back or logged in full (N5).
 */
@RestController
@RequestMapping("/api/events")
class TicketCheckInController {

    private final TicketCheckInService ticketCheckInService;

    TicketCheckInController(TicketCheckInService ticketCheckInService) {
        this.ticketCheckInService = ticketCheckInService;
    }

    @Operation(summary = "Check a ticket of the caller's published event in at the door",
            description = "Requires the ORGANIZER role. The event is first verified through event-service: "
                    + "an unknown event, an event of another organizer and a refused role there all answer the "
                    + "same 404 as a missing event, and a non-PUBLISHED event the caller owns answers 409 - none "
                    + "of them reveals anything about tickets. The code is looked up in the body only; an unknown "
                    + "code and a code of another event answer with the identical 404 Problem Detail, so codes of "
                    + "foreign events cannot be distinguished from typos (req 5.5). Inside the configurable window "
                    + "(opens 4 hours before and closes 12 hours after the event start, Europe/Warsaw) the VALID "
                    + "ticket flips to USED under the booking's pessimistic lock and the answer carries the guest "
                    + "name and seat; a second scan answers 409 with the first check-in time and a voided ticket a "
                    + "409 with its own message. A failing event-service answers 503 and changes no ticket.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Ticket checked in: guest name, seat "
                            + "(null for count reservations) and the UTC check-in time",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = CheckInResponse.class))),
                    @ApiResponse(responseCode = "400", description = "The code is missing or blank; the code "
                            + "itself is never echoed back",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "401", description = "Missing or unparsable X-User-Id header",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "403", description = "Caller is authenticated but not an ORGANIZER",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "404", description = "Event not owned by the caller or unknown, "
                            + "or no ticket of this event answers to the submitted code - a foreign event, another "
                            + "event's code and an unknown code never reveal that any ticket exists",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "409", description = "The event is not PUBLISHED, the check-in "
                            + "window is not open yet or has closed, the ticket was already checked in (the detail "
                            + "and checkedInAt name the first check-in time) or the ticket was voided",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "503", description = "event-service could not verify the event; "
                            + "no ticket was changed",
                            content = @Content(mediaType = "application/problem+json"))
            })
    @Parameters({
            @Parameter(name = AuthenticatedPrincipalArgumentResolver.USER_ID_HEADER,
                    in = ParameterIn.HEADER, required = true,
                    description = "Id of the calling organizer, injected by the gateway after token verification",
                    schema = @Schema(type = "integer", format = "int64")),
            @Parameter(name = AuthenticatedPrincipalArgumentResolver.USER_ROLE_HEADER,
                    in = ParameterIn.HEADER, required = true,
                    description = "Role of the caller, injected by the gateway; must be ORGANIZER",
                    schema = @Schema(type = "string", allowableValues = {"ORGANIZER"}))
    })
    @PostMapping("/{eventId}/check-in")
    CheckInResponse checkIn(
            @Parameter(hidden = true) AuthenticatedPrincipal principal,
            @PathVariable long eventId,
            @Valid @RequestBody CheckInRequest request) {
        return ticketCheckInService.checkIn(eventId, request.code(), principal);
    }
}
