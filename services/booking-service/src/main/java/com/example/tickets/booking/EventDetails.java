package com.example.tickets.booking;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * The public event view booking-service keeps from event-service. {@code venue}, {@code city},
 * {@code date} and {@code startsAt} are only read when serving the customer ticket list (#237,
 * assumption 6: tickets always show the current event data); a missing event-service cannot send
 * them to an older booking-service, so every field beyond {@code id}, {@code name} and
 * {@code price} may arrive as null.
 */
public record EventDetails(long id,
                           String name,
                           String venue,
                           String city,
                           LocalDate date,
                           LocalDateTime startsAt,
                           BigDecimal price) {

    public EventDetails(long id, String name, BigDecimal price) {
        this(id, name, null, null, null, null, price);
    }
}
