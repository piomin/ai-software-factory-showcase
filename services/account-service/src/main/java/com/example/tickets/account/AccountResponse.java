package com.example.tickets.account;

/**
 * Registration result. Deliberately carries no password and no password hash.
 */
public record AccountResponse(Long id, String email, String displayName) {

    static AccountResponse from(Customer customer) {
        return new AccountResponse(customer.getId(), customer.getEmail(), customer.getDisplayName());
    }
}
