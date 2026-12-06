package com.example.tickets.event;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * Organizer-facing endpoints of event-service. Identity comes from the {@code X-User-Id} /
 * {@code X-User-Role} headers injected by the gateway (issue #143) and is resolved into an
 * {@link AuthenticatedPrincipal}; nothing is read from the body and the public endpoints of
 * {@link EventController} stay open (issue #149, req 1.3/1.4, 2.1-2.4, N5).
 */
@RestController
@RequestMapping("/api/events")
class EventManagementController {

    private final EventService eventService;

    EventManagementController(EventService eventService) {
        this.eventService = eventService;
    }

    @Operation(summary = "Create a draft event owned by the authenticated organizer",
            description = "Requires the ORGANIZER role in the X-User-Role header set by the gateway. "
                    + "The new event is DRAFT, owned by the caller, with its ticket pool equal to the "
                    + "requested capacity; the owner is never taken from the request body.",
            responses = {
                    @ApiResponse(responseCode = "201", description = "Draft event created",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = EventManagementResponse.class))),
                    @ApiResponse(responseCode = "400", description = "Validation failed, the offending field "
                            + "is named in the errors map",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "401", description = "Missing or unparsable X-User-Id header",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "403", description = "Caller is authenticated but not an ORGANIZER",
                            content = @Content(mediaType = "application/problem+json"))
            })
    @Parameters({
            @Parameter(name = AuthenticatedPrincipalArgumentResolver.USER_ID_HEADER,
                    in = ParameterIn.HEADER, required = true,
                    description = "Id of the caller, injected by the gateway after token verification",
                    schema = @Schema(type = "integer", format = "int64")),
            @Parameter(name = AuthenticatedPrincipalArgumentResolver.USER_ROLE_HEADER,
                    in = ParameterIn.HEADER,
                    description = "Role of the caller, injected by the gateway; must be ORGANIZER",
                    schema = @Schema(type = "string", allowableValues = {"ORGANIZER"}))
    })
    @PostMapping
    ResponseEntity<EventManagementResponse> createEvent(
            @Parameter(hidden = true) AuthenticatedPrincipal principal,
            @Valid @RequestBody EventCreateRequest request) {
        Event event = eventService.createDraft(principal, request);
        return ResponseEntity.created(URI.create("/api/events/" + event.getId()))
                .body(EventManagementResponse.from(event));
    }
}
