package com.example.tickets.account;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.ArrayList;
import java.util.List;

/**
 * RFC 9457 responses for the account endpoints, mirroring {@code BookingExceptionHandler}. Rejected
 * values are reported as field + rule only: the registration, login and password change payloads
 * carry raw passwords, so echoing values (BookingExceptionHandler style) would leak them into the
 * response (N1).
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

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail handleMethodArgumentNotValid(MethodArgumentNotValidException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST.value());
        problemDetail.setTitle("Validation Error");
        problemDetail.setDetail("Invalid request payload");

        List<FieldViolation> fieldErrors = new ArrayList<>();
        ex.getBindingResult().getFieldErrors().forEach(error ->
                fieldErrors.add(new FieldViolation(error.getField(), error.getDefaultMessage())));

        problemDetail.setProperty("fieldErrors", fieldErrors);
        return problemDetail;
    }

    /**
     * Byte-identical for unknown e-mail and wrong password (req 2.3): one exception type handled in
     * one place, with nothing request-specific in the body. Also answers a missing or non-numeric
     * X-Customer-Id header on the profile endpoints (issue #117), keeping that 401 in the same shape.
     */
    @ExceptionHandler(InvalidCredentialsException.class)
    ProblemDetail handleInvalidCredentials(InvalidCredentialsException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED.value());
        problemDetail.setTitle("Invalid credentials");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    /**
     * Locked account (issue #116): the body is byte-identical to {@link #handleInvalidCredentials}
     * so a lockout cannot be distinguished from a wrong password, only the {@code Retry-After}
     * header (whole remaining seconds, at least 1) is added.
     */
    @ExceptionHandler(AccountLockedException.class)
    ResponseEntity<ProblemDetail> handleLocked(AccountLockedException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED.value());
        problemDetail.setTitle("Invalid credentials");
        problemDetail.setDetail(ex.getMessage());
        long retryAfterSeconds = Math.max(1, ex.getRetryAfterSeconds());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds))
                .body(problemDetail);
    }

    /** The gateway-forwarded id matches no account (issue #117). */
    @ExceptionHandler(CustomerNotFoundException.class)
    ProblemDetail handleCustomerNotFound(CustomerNotFoundException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.NOT_FOUND.value());
        problemDetail.setTitle("Customer Not Found");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    /**
     * Authenticated caller failed the current-password check on a password change (issue #117):
     * a wrong value, not invalid credentials, so it is a 403 and never reveals the stored hash.
     */
    @ExceptionHandler(WrongPasswordException.class)
    ProblemDetail handleWrongPassword(WrongPasswordException ex) {
        ProblemDetail problemDetail = ProblemDetail.forStatus(HttpStatus.FORBIDDEN.value());
        problemDetail.setTitle("Wrong Password");
        problemDetail.setDetail(ex.getMessage());
        return problemDetail;
    }

    record FieldViolation(String field, String message) {}
}
