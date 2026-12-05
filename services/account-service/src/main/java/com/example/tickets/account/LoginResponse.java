package com.example.tickets.account;

/**
 * Successful login: the signed token plus the identity it carries, so clients do not have to parse
 * the JWT to know their role.
 */
public record LoginResponse(String token, String email, AccountRole role) {
}
