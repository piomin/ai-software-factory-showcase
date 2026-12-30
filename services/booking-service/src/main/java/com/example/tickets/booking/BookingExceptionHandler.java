package com.example.tickets.booking;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import jakarta.validation.ConstraintViolationException;
import java.util.ArrayList;
import java.util.List;

@RestControllerAdvice
class BookingExceptionHandler {

    @ExceptionHandler(BookingNotFoundException.class)
    ProblemDetail handleBookingNotFoundException(BookingNotFoundException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.NOT_FOUND.value());
        problemDetail.setTitle("Booking Not Found");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    @ExceptionHandler(EventNotFoundException.class)
    ProblemDetail handleEventNotFoundException(EventNotFoundException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(ex.getStatusCode().value());
        problemDetail.setTitle("Event Not Found");
        problemDetail.setDetail(ex.getReason());
        return problemDetail;
    }

    @ExceptionHandler(NotEnoughTicketsException.class)
    ProblemDetail handleNotEnoughTicketsException(NotEnoughTicketsException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(ex.getStatusCode().value());
        problemDetail.setTitle("Not Enough Tickets");
        problemDetail.setDetail(ex.getReason());
        return problemDetail;
    }

    /**
     * event-service refused a seat hold (req 4.2, 6.4): the same 409 the caller is used to, plus the
     * seats that made it fail under {@code unavailableSeats} so the UI can point them out. The seats
     * come from event-service's own Problem Details and are replayed unchanged.
     */
    @ExceptionHandler(SeatsUnavailableException.class)
    ProblemDetail handleSeatsUnavailableException(SeatsUnavailableException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Seats unavailable");
        problemDetail.setDetail(ex.getReason());
        problemDetail.setProperty("unavailableSeats", ex.getUnavailableSeats());
        return problemDetail;
    }

    @ExceptionHandler(SeatHoldNotFoundException.class)
    ProblemDetail handleSeatHoldNotFoundException(SeatHoldNotFoundException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(ex.getStatusCode().value());
        problemDetail.setTitle("Seat Hold Not Found");
        problemDetail.setDetail(ex.getReason());
        return problemDetail;
    }

    @ExceptionHandler(SeatHoldConflictException.class)
    ProblemDetail handleSeatHoldConflictException(SeatHoldConflictException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(ex.getStatusCode().value());
        problemDetail.setTitle("Seat Hold Conflict");
        problemDetail.setDetail(ex.getReason());
        return problemDetail;
    }

    @ExceptionHandler(ServiceUnavailableException.class)
    ProblemDetail handleServiceUnavailableException(ServiceUnavailableException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(ex.getStatusCode().value());
        problemDetail.setTitle("Service Unavailable");
        problemDetail.setDetail(ex.getReason());
        return problemDetail;
    }

    /**
     * Cancelling a confirmed booking whose ticket was already scanned (req 3.2, issue #231): the
     * holder used the ticket, so the money stays where it is and the caller must sort the refund out
     * with support instead.
     */
    @ExceptionHandler(TicketUsedException.class)
    ProblemDetail handleTicketUsed(TicketUsedException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Ticket Already Used");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    @ExceptionHandler(PaymentConflictException.class)
    ProblemDetail handlePaymentConflict(PaymentConflictException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Payment Conflict");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    @ExceptionHandler(BookingNotConfirmedException.class)
    ProblemDetail handleBookingNotConfirmed(BookingNotConfirmedException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Booking Not Confirmed");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    /**
     * A request that reached the service without the {@code X-Customer-Id} header the gateway
     * injects has no verifiable caller - answered 401 like the gateway itself does for anonymous
     * traffic (issue #135, req 4.1).
     */
    @ExceptionHandler(MissingRequestHeaderException.class)
    ProblemDetail handleMissingRequestHeader(MissingRequestHeaderException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED.value());
        problemDetail.setTitle("Unauthorized");
        problemDetail.setDetail("Missing required header: " + ex.getHeaderName());
        return problemDetail;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail handleInvalidCard(IllegalArgumentException ex) {
        // CardNumber.of messages describe the rule that failed and never echo the submitted number.
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST.value());
        problemDetail.setTitle("Invalid Card");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    /**
     * A request body that is well-formed but asks for seats and a ticket count at once, or for
     * neither (req 4.4, assumption 5) - the either-or rule cannot be expressed as a Bean Validation
     * constraint on the request record, so it is checked in the controller.
     */
    @ExceptionHandler(InvalidBookingRequestException.class)
    ProblemDetail handleInvalidBookingRequest(InvalidBookingRequestException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST.value());
        problemDetail.setTitle("Invalid Booking Request");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail handleConstraintViolation(ConstraintViolationException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST.value());
        problemDetail.setTitle("Validation Error");
        problemDetail.setDetail("Invalid booking request");

        List<FieldError> fieldErrors = new ArrayList<>();
        ex.getConstraintViolations().forEach(violation -> {
            fieldErrors.add(new FieldError(
                    violation.getPropertyPath().toString(),
                    violation.getInvalidValue(),
                    violation.getMessage()
            ));
        });

        problemDetail.setProperty("fieldErrors", fieldErrors);
        return problemDetail;
    }

    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
    ProblemDetail handleMethodArgumentNotValid(org.springframework.web.bind.MethodArgumentNotValidException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST.value());
        problemDetail.setTitle("Validation Error");
        problemDetail.setDetail("Invalid booking request");

        List<FieldError> fieldErrors = new ArrayList<>();
        ex.getBindingResult().getFieldErrors().forEach(error -> {
            fieldErrors.add(new FieldError(
                    error.getField(),
                    error.getRejectedValue(),
                    error.getDefaultMessage()
            ));
        });

        problemDetail.setProperty("fieldErrors", fieldErrors);
        return problemDetail;
    }

    record FieldError(String field, Object value, String message) {}
}
