package com.example.tickets.booking;

/**
 * Lifecycle of a ticket (#220, req 2.3): issued by the payment flow as {@link #VALID}, flipped to
 * {@link #USED} at a successful check-in, and to {@link #VOID} when the booking or the whole event
 * is cancelled after issuance. The three states are final: a used ticket never becomes valid
 * again and a void one never gets checked in, so the enum must keep exactly these values.
 */
public enum TicketStatus {
    VALID,
    USED,
    VOID
}
