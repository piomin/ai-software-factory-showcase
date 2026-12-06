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
