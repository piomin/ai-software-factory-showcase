package com.example.tickets.account;

/**
 * Profile of the authenticated customer (issue #117). Deliberately carries no password and no
 * password hash.
 */
public record ProfileResponse(String email, String displayName) {

    static ProfileResponse from(Customer customer) {
        return new ProfileResponse(customer.getEmail(), customer.getDisplayName());
    }
}
