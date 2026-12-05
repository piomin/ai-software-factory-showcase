package com.example.tickets.account;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Login accounts defined by configuration only: no registration UI and no database table is needed
 * to log in. {@code accounts.users[n].email/password/role} declares the accounts, and every e-mail
 * repeated in {@code accounts.organizers} is promoted to {@link AccountRole#ORGANIZER}; the role of
 * everybody else is {@link AccountRole#CUSTOMER}.
 *
 * <p>The organizer list is deployment specific, so it ships only in test and example configuration -
 * never with real addresses in the default profile.
 */
@ConfigurationProperties(prefix = "accounts")
record AccountsProperties(List<User> users, List<String> organizers, Jwt jwt) {

    private static final String FALLBACK_SECRET = "local-development-only-hs256-signing-key-change-me";
    private static final Duration FALLBACK_TTL = Duration.ofMinutes(15);

    AccountsProperties {
        users = users == null ? List.of() : List.copyOf(users);
        organizers = organizers == null ? List.of() : List.copyOf(organizers);
        jwt = jwt == null ? new Jwt(null, null) : jwt;
    }

    /**
     * A configured account. The role is optional; when it is left out and the e-mail is not listed
     * as an organizer the account logs in as a customer.
     */
    record User(String email, String password, AccountRole role) {

        boolean hasPassword() {
            return password != null && !password.isBlank();
        }
    }

    /**
     * Token signing configuration. The secret is read from {@code accounts.jwt.secret} and must be
     * overridden outside local development.
     */
    record Jwt(String secret, Duration ttl) {

        Jwt {
            secret = secret == null || secret.isBlank() ? FALLBACK_SECRET : secret;
            ttl = ttl == null ? FALLBACK_TTL : ttl;
        }
    }

    Optional<User> findUser(String email) {
        return users.stream().filter(user -> sameEmail(user.email(), email)).findFirst();
    }

    /**
     * The organizer list wins over a configured role so operators can promote an account without
     * touching the account entries themselves.
     */
    AccountRole roleFor(User user) {
        if (organizers.stream().anyMatch(organizer -> sameEmail(organizer, user.email()))) {
            return AccountRole.ORGANIZER;
        }
        return user.role() == null ? AccountRole.CUSTOMER : user.role();
    }

    private static boolean sameEmail(String left, String right) {
        return left != null && right != null && left.equalsIgnoreCase(right.trim());
    }
}
