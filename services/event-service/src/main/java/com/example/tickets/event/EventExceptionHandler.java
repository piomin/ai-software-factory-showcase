package com.example.tickets.event;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
class EventExceptionHandler {

    @ExceptionHandler(EventNotFoundException.class)
    ProblemDetail handleEventNotFoundException(EventNotFoundException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.NOT_FOUND.value());
        problemDetail.setTitle("Event Not Found");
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

    @ExceptionHandler(InvalidSeatHoldRequestException.class)
    ProblemDetail handleInvalidSeatHoldRequestException(InvalidSeatHoldRequestException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST.value());
        problemDetail.setTitle("Bad Request");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail handleMethodArgumentNotValidException(MethodArgumentNotValidException ex) {
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(error -> errors.putIfAbsent(error.getField(), String.valueOf(error.getDefaultMessage())));
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST.value());
        problemDetail.setTitle("Bad Request");
        problemDetail.setDetail("Invalid ticket reservation request");
        problemDetail.setProperty("errors", errors);
        return problemDetail;
    }
}
