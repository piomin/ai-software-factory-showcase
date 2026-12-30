package com.example.tickets.booking;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The window of {@link TicketCheckInService} with a directly constructed service and NON-default
 * durations (#248, req 5.2): proof that the boundaries really come from
 * {@code booking.checkin.opens-before-start} / {@code booking.checkin.closes-after-start} - with
 * 1h/2h the Warsaw window of a 12:00 local start is 11:00Z..14:00Z in June (CEST), not the
 * defaults' 08:00Z..22:00Z and not a naive UTC reading either.
 */
class TicketCheckInWindowTest {

    private static final long EVENT_ID = 7L;
    private static final long OWNER = 42L;
    private static final LocalDateTime STARTS_AT = LocalDateTime.of(2026, 6, 1, 12, 0);

    private TicketCheckInService serviceWith(String opensBefore, String closesAfter, Instant now) {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        EventServiceClient client = mock(EventServiceClient.class);
        when(client.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER"))
                .thenReturn(new OrganizerEventDetails(EVENT_ID, "PUBLISHED", STARTS_AT));

        Ticket ticket = new Ticket(1L, "code", 9L, EVENT_ID, "Parterre A 1",
                TicketStatus.VALID, STARTS_AT, null, null, "Guest One");
        TicketRepository tickets = mock(TicketRepository.class);
        when(tickets.findBookingIdByCodeAndEventId("code", EVENT_ID)).thenReturn(Optional.of(9L));
        when(tickets.findByCode("code")).thenReturn(Optional.of(ticket));
        BookingRepository bookings = mock(BookingRepository.class);
        Booking booking = new Booking(9L, EVENT_ID, "Customer 42", 1, Booking.Status.CONFIRMED,
                new BigDecimal("80.00"), STARTS_AT, STARTS_AT.plusMinutes(15));
        when(bookings.findByIdForUpdate(9L)).thenReturn(Optional.of(booking));

        return new TicketCheckInService(client, tickets, bookings,
                new CheckInProperties(java.time.Duration.parse(opensBefore),
                        java.time.Duration.parse(closesAfter)),
                clock);
    }

    /**
     * A 12:00 Warsaw-local start in June is 10:00Z (CEST). With a 1h/2h window the bounds are
     * 11:00 local = 09:00Z and 14:00 local = 12:00Z; with 3h/3h they are 07:00Z and 13:00Z -
     * so the properties demonstrably move the bounds, and the instants below can only be decided
     * correctly by the deliberate Warsaw conversion.
     */
    @ParameterizedTest
    @CsvSource({
            "PT1H, PT2H, 2026-06-01T08:59:59Z, reject",
            "PT1H, PT2H, 2026-06-01T09:00:00Z, accept",
            "PT1H, PT2H, 2026-06-01T12:00:00Z, accept",
            "PT1H, PT2H, 2026-06-01T12:00:01Z, reject",
            "PT3H, PT3H, 2026-06-01T06:59:59Z, reject",
            "PT3H, PT3H, 2026-06-01T07:00:00Z, accept",
            "PT3H, PT3H, 2026-06-01T13:00:01Z, reject"
    })
    void windowBounds_comeFromTheConfiguredDurations(String opens, String closes, String now, String expectation) {
        TicketCheckInService service = serviceWith(opens, closes, Instant.parse(now));
        AuthenticatedPrincipal organizer = new AuthenticatedPrincipal(OWNER, "ORGANIZER");

        if ("accept".equals(expectation)) {
            assertThat(service.checkIn(EVENT_ID, "code", organizer).guestName()).isEqualTo("Guest One");
        } else {
            assertThatThrownBy(() -> service.checkIn(EVENT_ID, "code", organizer))
                    .isInstanceOf(CheckInWindowException.class);
        }
    }

    @Test
    void defaults_areFourHoursBeforeAndTwelveHoursAfterStart() {
        CheckInProperties properties = new CheckInProperties(null, null);
        assertThat(properties.opensBeforeStart()).hasHours(4);
        assertThat(properties.closesAfterStart()).hasHours(12);
        // The empty @ConfigurationProperties binding (no property set at all) must also default.
        assertThat(new CheckInProperties(null, null).opensBeforeStart())
                .isEqualTo(CheckInProperties.DEFAULT_OPENS_BEFORE_START);
    }
}
