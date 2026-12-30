package com.example.tickets.account;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Normalization of {@link AuthProperties} (issue #218): configured and queried e-mails are matched
 * after trimming and lower-casing, so neither case nor surrounding whitespace decides the role.
 * A missing or blank list means everyone is a CUSTOMER.
 */
class AuthPropertiesTest {

    @Test
    void configuredEmailWithCaseAndWhitespace_stillMatchesOrganizer() {
        AuthProperties properties = new AuthProperties(List.of("  Boss@Example.COM  "));

        assertThat(properties.isOrganizer("boss@example.com")).isTrue();
        assertThat(properties.roleFor("   BOSS@Example.com")).isEqualTo(AuthProperties.ROLE_ORGANIZER);
    }

    @Test
    void emailNotInConfiguredList_resolvesToCustomer() {
        AuthProperties properties = new AuthProperties(List.of("boss@example.com"));

        assertThat(properties.isOrganizer("boss@example.org")).isFalse();
        assertThat(properties.roleFor("boss@example.org")).isEqualTo(AuthProperties.ROLE_CUSTOMER);
        assertThat(properties.roleFor(null)).isEqualTo(AuthProperties.ROLE_CUSTOMER);
    }

    @Test
    void missingListMeansEveryoneIsCustomer() {
        assertThat(new AuthProperties(null).roleFor("boss@example.com"))
                .isEqualTo(AuthProperties.ROLE_CUSTOMER);
    }

    @Test
    void blankAndNullConfiguredEntriesAreIgnoredSoNothingMatchesTheEmptyString() {
        List<String> configured = new ArrayList<>(Arrays.asList(null, "", "   "));

        AuthProperties properties = new AuthProperties(configured);

        assertThat(properties.organizerEmails()).isEmpty();
        assertThat(properties.isOrganizer("   ")).isFalse();
    }
}
