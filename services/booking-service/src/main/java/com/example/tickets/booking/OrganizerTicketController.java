package com.example.tickets.booking;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Organizer ticket roster of one event (#251): counters and a per-ticket list for the organizer of
 * that event. The gateway routes exactly this path of {@code /api/events/**} here and role-gates it
 * to verified ORGANIZER tokens; inside the service {@link AuthenticatedPrincipalArgumentResolver}
 * re-checks the identity headers, so a call that bypasses the gateway still needs a verified caller.
 * No answer carries a ticket code (N5).
 */
@RestController
@RequestMapping("/api/events")
class OrganizerTicketController {

    private final OrganizerTicketService organizerTicketService;

    OrganizerTicketController(OrganizerTicketService organizerTicketService) {
        this.organizerTicketService = organizerTicketService;
    }

    @Operation(summary = "List the tickets of the caller's event with issued/checked-in/remaining counters",
            description = "Requires the ORGANIZER role. The event is verified through event-service first: an "
                    + "unknown event, an event of another organizer and a refused role there all answer the same "
                    + "404 as a missing event, so the endpoint cannot probe which events hold tickets. Unlike the "
                    + "check-in the event needs no particular status - the roster belongs to its owner in any "
                    + "state. VOID tickets are excluded from every counter (issued = VALID + USED, checkedIn = "
                    + "USED, remaining = VALID only); the row list still shows VOID rows with their status. Rows "
                    + "carry guest name, seat (null for count reservations), status and the UTC check-in time - "
                    + "never a ticket code, not even masked.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Counters and the code-free ticket rows",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = OrganizerTicketListResponse.class))),
                    @ApiResponse(responseCode = "401", description = "Missing or unparsable X-User-Id header",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "403", description = "Caller is authenticated but not an ORGANIZER",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "404", description = "Event not owned by the caller or unknown; "
                            + "the answer never reveals whether any ticket exists for that id",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "503", description = "event-service could not verify the event",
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
    @GetMapping("/{eventId}/tickets")
    OrganizerTicketListResponse ticketList(
            @Parameter(hidden = true) AuthenticatedPrincipal principal,
            @PathVariable long eventId) {
        return organizerTicketService.ticketList(eventId, principal);
    }
}
