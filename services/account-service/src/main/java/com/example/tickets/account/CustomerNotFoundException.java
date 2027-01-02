package com.example.tickets.account;

/**
 * Raised when the identifier forwarded by the gateway matches no account (issue #117). The message
 * is the client-facing Problem Details detail and never contains the identifier itself.
 */
public class CustomerNotFoundException extends RuntimeException {

    public CustomerNotFoundException() {
        super("No account exists for this identifier");
    }
}
