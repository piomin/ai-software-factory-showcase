package com.example.tickets.account;

/**
 * Raised when the current password supplied for a password change does not match the stored hash
 * (issue #117). The caller is already authenticated, so this is a wrong value rather than invalid
 * credentials; the message never contains either password.
 */
public class WrongPasswordException extends RuntimeException {

    public WrongPasswordException() {
        super("Current password is incorrect");
    }
}
