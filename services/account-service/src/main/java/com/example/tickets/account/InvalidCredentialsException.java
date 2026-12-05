package com.example.tickets.account;

/**
 * Raised when the e-mail is not a configured account or the password does not match. The message is
 * deliberately identical for both cases and mentions neither value, so the 401 response cannot be
 * used to discover which accounts exist.
 */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException() {
        super("The e-mail or password is incorrect");
    }
}
