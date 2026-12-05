package com.example.tickets.account;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Role resolution and defaults of the configuration-driven accounts, including the negative cases
 * (no accounts at all, account without a password).
 */
class AccountsPropertiesTest {

    private static AccountsProperties properties(List<AccountsProperties.User> users, List<String> organizers) {
        return new AccountsProperties(users, organizers, null);
    }

    @Test
    void organizerListGrantsOrganizer_evenWithDifferentCasing() {
        AccountsProperties properties = properties(
                List.of(new AccountsProperties.User("ada@example.com", "secret", null)),
                List.of("ADA@EXAMPLE.COM"));

        AccountsProperties.User user = properties.findUser("ada@example.com").orElseThrow();

        assertThat(properties.roleFor(user)).isEqualTo(AccountRole.ORGANIZER);
    }

    @Test
    void configuredRoleIsKept_whenEMailIsNotAnOrganizer() {
        AccountsProperties properties = properties(
                List.of(new AccountsProperties.User("staff@example.com", "secret", AccountRole.ORGANIZER)),
                List.of());

        assertThat(properties.roleFor(properties.findUser("staff@example.com").orElseThrow()))
                .isEqualTo(AccountRole.ORGANIZER);
    }

    @Test
    void accountWithoutRoleAndOrganizerEntry_isACustomer() {
        AccountsProperties properties = properties(
                List.of(new AccountsProperties.User("bob@example.com", "secret", null)),
                List.of("ada@example.com"));

        assertThat(properties.roleFor(properties.findUser("bob@example.com").orElseThrow()))
                .isEqualTo(AccountRole.CUSTOMER);
    }

    @Test
    void configuredEMailIsFoundIgnoringCaseAndSurroundingBlanks() {
        AccountsProperties properties = properties(
                List.of(new AccountsProperties.User("bob@example.com", "secret", null)), List.of());

        assertThat(properties.findUser(" BOB@Example.com ")).isPresent();
    }

    @Test
    void unknownEMailIsNotFound() {
        AccountsProperties properties = properties(
                List.of(new AccountsProperties.User("bob@example.com", "secret", null)), List.of());

        assertThat(properties.findUser("nobody@example.com")).isEmpty();
        assertThat(properties.findUser(null)).isEmpty();
    }

    @Test
    void accountWithoutPassword_neverAcceptsAValue() {
        assertThat(new AccountsProperties.User("ada@example.com", "", null).hasPassword()).isFalse();
        assertThat(new AccountsProperties.User("ada@example.com", null, null).hasPassword()).isFalse();
        assertThat(new AccountsProperties.User("ada@example.com", "secret", null).hasPassword()).isTrue();
    }

    @Test
    void noAccountsConfigured_yieldsEmptyAccountsAndUsableTokenDefaults() {
        AccountsProperties properties = new AccountsProperties(null, null, null);

        assertThat(properties.users()).isEmpty();
        assertThat(properties.organizers()).isEmpty();
        assertThat(properties.findUser("nobody@example.com")).isEmpty();
        assertThat(properties.jwt().ttl()).isEqualTo(Duration.ofMinutes(15));
        assertThat(properties.jwt().secret()).isNotBlank();
    }
}
