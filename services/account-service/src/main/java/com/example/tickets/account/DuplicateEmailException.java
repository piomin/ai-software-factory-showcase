package com.example.tickets.account;

/**
 * Raised when an e-mail is already registered (req 1.4). The message is the client-facing
 * Problem Details detail and never contains the e-mail itself.
 */
public class DuplicateEmailException extends RuntimeException {

    public DuplicateEmailException() {
        super("An account with this e-mail address already exists");
    }
}
