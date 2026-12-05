package com.example.tickets.account;

/**
 * Role carried in the {@code role} claim of an issued login token. Only e-mails listed in
 * {@code accounts.organizers} become organizers, everyone else is a customer.
 */
public enum AccountRole {

    CUSTOMER,
    ORGANIZER
}
