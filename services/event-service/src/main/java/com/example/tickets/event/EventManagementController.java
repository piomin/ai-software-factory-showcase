package com.example.tickets.event;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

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
    private final EventCancellationService eventCancellationService;

    EventManagementController(EventService eventService, EventCancellationService eventCancellationService) {
        this.eventService = eventService;
        this.eventCancellationService = eventCancellationService;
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

    @Operation(summary = "List the caller's own events",
            description = "Requires the ORGANIZER role. Returns every event owned by the caller in any status - "
                    + "drafts included - newest start first, each with its capacity (availableTickets + soldTickets), "
                    + "sold and available ticket counters and cancellation state. Seeded events without an owner "
                    + "are never included.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The organizer's own events, newest first",
                            content = @Content(mediaType = "application/json",
                                    array = @ArraySchema(schema = @Schema(implementation = OwnerEventResponse.class)))),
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
    @GetMapping("/mine")
    List<OwnerEventResponse> listOwnedEvents(
            @Parameter(hidden = true) AuthenticatedPrincipal principal) {
        return eventService.listOwned(principal).stream()
                .map(OwnerEventResponse::from)
                .toList();
    }

    @Operation(summary = "Read the full details of an owned event",
            description = "Requires the ORGANIZER role. Returns the management view of an event owned by the caller, "
                    + "including the description and the cancellation reason. An event owned by another organizer, a "
                    + "seeded event without an owner and an unknown id are all answered with the same 404 Problem "
                    + "Detail as a missing event, so none of them can be distinguished (req 4.3).",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Full management view of the owned event",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = EventManagementResponse.class))),
                    @ApiResponse(responseCode = "401", description = "Missing or unparsable X-User-Id header",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "403", description = "Caller is authenticated but not an ORGANIZER",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "404", description = "Event not owned by the caller or unknown",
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
    @GetMapping("/{id}/management")
    EventManagementResponse getOwnedEvent(
            @Parameter(hidden = true) AuthenticatedPrincipal principal,
            @PathVariable long id) {
        return EventManagementResponse.from(eventService.ownedOrThrow(principal, id));
    }

    @Operation(summary = "Publish a draft event",
            description = "Requires the ORGANIZER role. Moves the caller's own event from DRAFT to PUBLISHED so it "
                    + "appears in the public catalogue, which is only allowed while its start is still in the "
                    + "future - a draft whose date already passed is refused with a 400 naming startsAt. Any other "
                    + "status transition, i.e. publishing an event that is already PUBLISHED, CANCELLED or "
                    + "FINISHED, is refused by the central status guard with a 409 Problem Detail naming the "
                    + "current and the requested status. The write is guarded by the event's version column, so "
                    + "the second of two parallel publishes also gets that 409. An event of another organizer, a "
                    + "seeded event without an owner and an unknown id all answer the same 404.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The event is now PUBLISHED",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = EventManagementResponse.class))),
                    @ApiResponse(responseCode = "400", description = "The event starts in the past, "
                            + "the offending field is named in the errors map",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "401", description = "Missing or unparsable X-User-Id header",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "403", description = "Caller is authenticated but not an ORGANIZER",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "404", description = "Event not owned by the caller or unknown",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "409", description = "Publishing is not allowed from the current "
                            + "status - currentStatus and requestedStatus in the body name the rejected transition - "
                            + "or the event was published by a concurrent request, which is reported with the title "
                            + "Conflict and without those two properties",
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
    @PostMapping("/{id}/publish")
    EventManagementResponse publishEvent(
            @Parameter(hidden = true) AuthenticatedPrincipal principal,
            @PathVariable long id) {
        return EventManagementResponse.from(eventService.publish(principal, id));
    }

    @Operation(summary = "Cancel a published event with a reason and refund its reservations",
            description = "Requires the ORGANIZER role. Cancels the caller's own event with the reason the "
                    + "organizer gives: the event becomes CANCELLED - out of the catalogue and not reservable any "
                    + "more - the reason is stored with it, and booking-service is asked to cancel and refund every "
                    + "reservation of that event. When that sweep answers complete the cancellation is settled and "
                    + "the answer is 200 with refundsPending=false. When booking-service cannot be reached or reports "
                    + "an incomplete sweep, the event stays CANCELLED with its cancellation still pending and the "
                    + "answer is 202 with refundsPending=true, so the organizer sees 'refunds still in progress'; "
                    + "calling again runs the sweep once more until it completes, and the sweep is idempotent, so no "
                    + "reservation is refunded twice. Cancelling an event that is already CANCELLED is allowed and "
                    + "answers the same way - the reason of the first call is kept unless a different one is "
                    + "supplied - while a DRAFT or an event that already took place is refused by the central status "
                    + "guard with a 409. An event of another organizer, a seeded event without an owner and an "
                    + "unknown id all answer the same 404.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The event is CANCELLED and every reservation "
                            + "of it was cancelled and refunded",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = EventCancelResponse.class))),
                    @ApiResponse(responseCode = "202", description = "The event is CANCELLED but the refunds are not "
                            + "settled yet - refundsPending=true and the organizer should call again",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = EventCancelResponse.class))),
                    @ApiResponse(responseCode = "400", description = "The reason is missing, blank or longer than "
                            + "500 characters - the offending field is named in the errors map",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "401", description = "Missing or unparsable X-User-Id header",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "403", description = "Caller is authenticated but not an ORGANIZER",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "404", description = "Event not owned by the caller or unknown",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "409", description = "Cancelling is not allowed from the current "
                            + "status - an event is cancelled while it is PUBLISHED, so a DRAFT and an event that "
                            + "already took place are refused with currentStatus and requestedStatus naming the "
                            + "rejected transition - or the event was changed by a concurrent request",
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
    @PostMapping("/{id}/cancel")
    ResponseEntity<EventCancelResponse> cancelEvent(
            @Parameter(hidden = true) AuthenticatedPrincipal principal,
            @PathVariable long id,
            @Valid @RequestBody EventCancelRequest request) {
        EventCancelResponse cancellation = eventCancellationService.cancel(principal, id, request.reason());
        return ResponseEntity
                .status(cancellation.refundsPending() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .body(cancellation);
    }

    @Operation(summary = "Edit a draft or a published event",
            description = "Requires the ORGANIZER role. Rewrites every editable field of the caller's own event - "
                    + "name, description, venue, city, startsAt, price and capacity. A DRAFT is edited under the "
                    + "same rules as creation: the start has to stay in the future and the new capacity has to cover "
                    + "the tickets already sold. A PUBLISHED event may additionally be moved to any date - including "
                    + "a past one, because the future-date rule belongs to create and publish only - while the "
                    + "capacity floor and the ticket-pool reset (availableTickets = capacity - soldTickets) apply to "
                    + "both. Its price is still editable while nothing is sold, but once tickets are reserved the "
                    + "price is frozen and any attempt to change it is refused with a 409; sending the unchanged "
                    + "price is accepted. A capacity below the tickets already sold is a 400 naming both numbers; a "
                    + "start not in the future on a draft is a 400 naming startsAt. The status is never changed by an "
                    + "edit. An event of another organizer, a seeded event without an owner and an unknown id all "
                    + "answer the same 404; a status an edit is not allowed from is refused by the central status "
                    + "guard with a 409 naming it.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The event is updated and returned with its new values",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = EventManagementResponse.class))),
                    @ApiResponse(responseCode = "400", description = "Validation failed - a blank field, a start not in "
                            + "the future on a draft, or a capacity below the tickets already sold (the detail names "
                            + "both the sold and the requested values) - the offending field is named in the errors map",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "401", description = "Missing or unparsable X-User-Id header",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "403", description = "Caller is authenticated but not an ORGANIZER",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "404", description = "Event not owned by the caller or unknown",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "409", description = "Editing is not allowed from the current status - "
                            + "currentStatus and requestedStatus in the body name the rejected transition - or a "
                            + "published event already sold tickets and the request tried to change its frozen price, "
                            + "which is reported with the title Event Price Frozen",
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
    @PutMapping("/{id}/management")
    EventManagementResponse updateEvent(
            @Parameter(hidden = true) AuthenticatedPrincipal principal,
            @PathVariable long id,
            @Valid @RequestBody EventUpdateRequest request) {
        return EventManagementResponse.from(eventService.updateEvent(principal, id, request));
    }

    @Operation(summary = "Delete a draft event that handed out no tickets",
            description = "Requires the ORGANIZER role. Removes the caller's own draft outright while it sold no "
                    + "tickets and no seat hold was ever issued for it, answered 204 with no body. A draft that "
                    + "already has sold tickets or an open reservation is kept and answered 409 telling the owner to "
                    + "cancel instead of delete; deleting a PUBLISHED event is refused by the central status guard "
                    + "with a 409 for the same reason. An event of another organizer, a seeded event without an owner "
                    + "and an unknown id all answer the same 404.",
            responses = {
                    @ApiResponse(responseCode = "204", description = "The empty draft was deleted, no body is returned",
                            content = @Content),
                    @ApiResponse(responseCode = "401", description = "Missing or unparsable X-User-Id header",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "403", description = "Caller is authenticated but not an ORGANIZER",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "404", description = "Event not owned by the caller or unknown",
                            content = @Content(mediaType = "application/problem+json")),
                    @ApiResponse(responseCode = "409", description = "The event still has tickets taken or an open "
                            + "seat hold, or its status only allows cancelling it - the detail tells the owner to "
                            + "cancel instead of delete",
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
    @DeleteMapping("/{id}/management")
    ResponseEntity<Void> deleteEvent(
            @Parameter(hidden = true) AuthenticatedPrincipal principal,
            @PathVariable long id) {
        eventService.deleteDraft(principal, id);
        return ResponseEntity.noContent().build();
    }
}
