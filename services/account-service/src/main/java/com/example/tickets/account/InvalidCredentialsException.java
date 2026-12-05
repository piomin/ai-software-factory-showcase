package com.example.tickets.account;

/**
 * Raised for an unknown e-mail and for a wrong password alike (req 2.3): one type, one message and
 * one handler make the two 401 responses byte-identical, so login cannot be used to enumerate
 * accounts. The message is the client-facing Problem Details detail and never contains the
 * submitted e-mail or password.
 */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException() {
        super("E-mail address or password is incorrect");
    }
}
