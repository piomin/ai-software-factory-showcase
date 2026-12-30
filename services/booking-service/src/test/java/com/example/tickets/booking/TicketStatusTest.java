package com.example.tickets.booking;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Req 2.3 (#220): the ticket lifecycle has exactly three states — issued (VALID), consumed by a
 * check-in (USED), cancelled (VOID). Any added or renamed value breaks every consumer switching
 * on the status, so the enum is pinned here.
 */
class TicketStatusTest {

    @Test
    void hasExactlyValidUsedVoid_inThatOrder() {
        assertThat(TicketStatus.values()).containsExactly(
                TicketStatus.VALID, TicketStatus.USED, TicketStatus.VOID);
    }
}
