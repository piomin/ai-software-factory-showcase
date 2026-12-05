package com.example.tickets.account;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.ArrayList;
import java.util.List;

/**
 * RFC 9457 responses for the account endpoints, mirroring {@code BookingExceptionHandler}. Rejected
 * values are reported as field + rule only: both payloads carry a raw password, so echoing values
 * (BookingExceptionHandler style) would leak it into the response (N1). A failed login answers with
 * the same generic detail whether the e-mail is unknown or the password is wrong.
 */
@RestControllerAdvice
class AccountExceptionHandler {

    @ExceptionHandler(DuplicateEmailException.class)
    ProblemDetail handleDuplicateEmail(DuplicateEmailException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.CONFLICT.value());
        problemDetail.setTitle("Duplicate E-mail");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    ProblemDetail handleInvalidCredentials(InvalidCredentialsException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED.value());
        problemDetail.setTitle("Invalid Credentials");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail handleMethodArgumentNotValid(MethodArgumentNotValidException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST.value());
        problemDetail.setTitle("Validation Error");
        problemDetail.setDetail("Invalid request");

        List<FieldViolation> fieldErrors = new ArrayList<>();
        ex.getBindingResult().getFieldErrors().forEach(error ->
                fieldErrors.add(new FieldViolation(error.getField(), error.getDefaultMessage())));

        problemDetail.setProperty("fieldErrors", fieldErrors);
        return problemDetail;
    }

    record FieldViolation(String field, String message) {}
}
