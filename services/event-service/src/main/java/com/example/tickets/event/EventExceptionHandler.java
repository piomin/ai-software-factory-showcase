package com.example.tickets.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * RFC 9457 Problem Details for every error of event-service.
 *
 * <p>{@code @Order} matters: with {@code spring.mvc.problemdetails.enabled=true} Spring Boot
 * registers its own catch-all advice, and without a precedence validation errors would be answered
 * by that advice with a generic "Invalid request content." body that never names the offending
 * field (issue #149, req 3.2).
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
class EventExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(EventExceptionHandler.class);

    @ExceptionHandler(EventNotFoundException.class)
    ProblemDetail handleEventNotFoundException(EventNotFoundException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.NOT_FOUND.value());
        problemDetail.setTitle("Event Not Found");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    /**
     * A reservation for an event that is not on sale. 415 is used instead of 409 so the only
     * conflict booking-service ever sees stays the "sold out" one; the status is not about the
     * request body at all, it is only chosen to be unambiguous for that internal caller.
     */
    @ExceptionHandler(EventNotReservableException.class)
    ProblemDetail handleEventNotReservableException(EventNotReservableException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value());
        problemDetail.setTitle("Event Not Reservable");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    @ExceptionHandler(NotEnoughTicketsException.class)
    ProblemDetail handleNotEnoughTicketsException(NotEnoughTicketsException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(ex.getStatusCode().value());
        problemDetail.setTitle("Not Enough Tickets");
        problemDetail.setDetail(ex.getReason());
        return problemDetail;
    }

    @ExceptionHandler(SeatHoldNotFoundException.class)
    ProblemDetail handleSeatHoldNotFoundException(SeatHoldNotFoundException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.NOT_FOUND.value());
        problemDetail.setTitle("Seat Hold Not Found");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    @ExceptionHandler(SeatsUnavailableException.class)
    ProblemDetail handleSeatsUnavailableException(SeatsUnavailableException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Seats unavailable");
        problemDetail.setDetail(ex.getMessage());
        problemDetail.setProperty("unavailableSeats", ex.getUnavailableSeats());
        return problemDetail;
    }

    @ExceptionHandler(SeatHoldNotSellableException.class)
    ProblemDetail handleSeatHoldNotSellableException(SeatHoldNotSellableException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Seat Hold Not Sellable");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    /**
     * A delete refused because the draft still handed tickets to customers or has an open seat hold.
     * Distinct from {@link IllegalEventTransitionException} - the status would allow a delete here, it
     * is the taken tickets that block it - so the detail names them and tells the owner to cancel
     * instead (issue #168, req 4.7).
     */
    @ExceptionHandler(EventHasTicketsException.class)
    ProblemDetail handleEventHasTicketsException(EventHasTicketsException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Event Has Tickets");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    /**
     * An edit of a published event that tries to change the ticket price after tickets were reserved
     * for it. The price the customers booked at is binding from the first reservation on, so the
     * rejection is a conflict on the current state of the event rather than a bad request body
     * (issue #172, req 4.6).
     */
    @ExceptionHandler(EventPriceFrozenException.class)
    ProblemDetail handleEventPriceFrozenException(EventPriceFrozenException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Event Price Frozen");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    /**
     * A lifecycle action the status of the event does not allow. Both statuses travel as properties
     * as well as inside {@code detail}, so an organizer client can branch on them instead of parsing
     * the message (issue #163, req 3.3-3.6). Deleting an event has no resulting status, so
     * {@code requestedStatus} is simply absent there.
     */
    @ExceptionHandler(IllegalEventTransitionException.class)
    ProblemDetail handleIllegalEventTransitionException(IllegalEventTransitionException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Illegal Event Status Transition");
        problemDetail.setDetail(ex.getMessage());
        if (ex.getCurrentStatus() != null) {
            problemDetail.setProperty("currentStatus", ex.getCurrentStatus().name());
        }
        if (ex.getRequestedStatus() != null) {
            problemDetail.setProperty("requestedStatus", ex.getRequestedStatus().name());
        }
        return problemDetail;
    }

    /**
     * A lost concurrent update: another request wrote the same row first - typically the second of
     * two parallel publishes of one event - or the database refused to hand out the row lock in
     * time. Both are a conflict the caller can retry after reloading, never a server error, and the
     * internals of the data-access exception stay out of the response (issue #163, N6).
     */
    @ExceptionHandler(ConcurrencyFailureException.class)
    ProblemDetail handleConcurrencyFailureException(ConcurrencyFailureException ex) {
        log.debug("Rejected concurrent update: {}", ex.toString());
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Conflict");
        problemDetail.setDetail("The event was changed by a concurrent request, please reload it and retry");
        return problemDetail;
    }

    @ExceptionHandler(InvalidSeatHoldRequestException.class)
    ProblemDetail handleInvalidSeatHoldRequestException(InvalidSeatHoldRequestException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST.value());
        problemDetail.setTitle("Bad Request");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    /**
     * Reports every rejected request body the same way - the {@code errors} map keys the offending
     * field and {@code detail} names it, for a ticket reservation as well as for event creation.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail handleMethodArgumentNotValidException(MethodArgumentNotValidException ex) {
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(error -> errors.putIfAbsent(error.getField(), String.valueOf(error.getDefaultMessage())));
        return validationProblem(errors);
    }

    /**
     * A rule checked in code rather than by Bean Validation (e.g. "startsAt must be in the future")
     * is reported exactly like a constraint violation, naming the field (issue #149, req 3.2).
     */
    @ExceptionHandler(EventValidationException.class)
    ProblemDetail handleEventValidationException(EventValidationException ex) {
        return validationProblem(Map.of(ex.getField(), ex.getMessage()));
    }

    /**
     * No verifiable caller: the request reached the service without the {@code X-User-Id} header the
     * gateway injects for authenticated traffic (issue #149, req 2.1).
     */
    @ExceptionHandler(UnauthorizedException.class)
    ProblemDetail handleUnauthorizedException(UnauthorizedException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED.value());
        problemDetail.setTitle("Unauthorized");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    /**
     * Authenticated caller without the required role (issue #149, req 2.2).
     */
    @ExceptionHandler(ForbiddenException.class)
    ProblemDetail handleForbiddenException(ForbiddenException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.FORBIDDEN.value());
        problemDetail.setTitle("Forbidden");
        problemDetail.setDetail(ex.getMessage());
        problemDetail.setProperty("requiredRole", ex.getRequiredRole());
        return problemDetail;
    }

    private static ProblemDetail validationProblem(Map<String, String> errors) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST.value());
        problemDetail.setTitle("Bad Request");
        problemDetail.setDetail(validationDetail(errors));
        problemDetail.setProperty("errors", errors);
        return problemDetail;
    }

    /**
     * Names the first offending field so the failing field is visible in {@code detail} as well as
     * in the {@code errors} map (issue #149).
     */
    private static String validationDetail(Map<String, String> errors) {
        if (errors.isEmpty()) {
            return "Invalid request";
        }
        Map.Entry<String, String> first = errors.entrySet().iterator().next();
        String more = errors.size() > 1 ? " (and " + (errors.size() - 1) + " more)" : "";
        return "Validation failed for field '" + first.getKey() + "': " + first.getValue() + more;
    }
}
