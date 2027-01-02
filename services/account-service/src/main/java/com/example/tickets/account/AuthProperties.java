package com.example.tickets.account;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Login-time role configuration (issue #218, part of #214 req 1.1):
 * {@code tickets.auth.organizer-emails} is the list of e-mail addresses whose accounts receive the
 * {@code ORGANIZER} role in the login JWT; every other account gets {@code CUSTOMER}. Both the
 * configured entries and the queried account e-mail are normalized (trimmed, lower-cased) so a
 * difference in case or surrounding whitespace cannot change the outcome.
 *
 * <p>The list is consulted at login only — tokens are stateless (assumption 2 of #214), so a list
 * change takes effect from the next login and issued tokens keep their role until they expire.
 * There is deliberately no role column; the database stays untouched.
 */
@ConfigurationProperties(prefix = "tickets.auth")
public record AuthProperties(List<String> organizerEmails) {

    static final String ROLE_ORGANIZER = "ORGANIZER";
    static final String ROLE_CUSTOMER = "CUSTOMER";

    public AuthProperties {
        organizerEmails = organizerEmails == null
                ? List.of()
                : organizerEmails.stream()
                        .filter(Objects::nonNull)
                        .map(AuthProperties::normalize)
                        .filter(email -> !email.isEmpty())
                        .toList();
    }

    boolean isOrganizer(String email) {
        return organizerEmails.contains(normalize(email));
    }

    String roleFor(String email) {
        return isOrganizer(email) ? ROLE_ORGANIZER : ROLE_CUSTOMER;
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
