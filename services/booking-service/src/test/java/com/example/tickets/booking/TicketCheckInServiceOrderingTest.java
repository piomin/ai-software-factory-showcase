package com.example.tickets.booking;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Call-order guarantees of {@link TicketCheckInService} against mocked collaborators (the real
 * repositories are Spring Data proxies, so this ordering can only be asserted on mocks):
 * the event verification happens BEFORE the ticket table is touched (N3/N6 - a failing event-service
 * never reads or changes a ticket), and the pessimistic booking lock is taken BEFORE the ticket
 * entity is loaded (N2 - a ticket read before the lock could carry a state a concurrent cancel had
 * already committed). Also pins that the window is checked before the USED/VOID dispatch, so an
 * out-of-window scan of an already-used ticket reports the window, not the double scan.
 */
class TicketCheckInServiceOrderingTest {

    private static final long EVENT_ID = 11L;
    private static final long BOOKING_ID = 12L;
    private static final long OWNER = 5L;
    private static final String CODE = "secret-code";
    /** June 12:00 Warsaw start = 10:00Z; a 4h/12h window is 06:00Z..22:00Z. */
    private static final LocalDateTime STARTS_AT = LocalDateTime.of(2026, 6, 1, 12, 0);
    private static final Instant INSIDE_WINDOW = Instant.parse("2026-06-01T10:00:00Z");
    private static final Instant OUTSIDE_WINDOW = Instant.parse("2026-06-01T05:59:59Z");

    private final EventServiceClient eventServiceClient = mock(EventServiceClient.class);
    private final TicketRepository ticketRepository = mock(TicketRepository.class);
    private final BookingRepository bookingRepository = mock(BookingRepository.class);

    private TicketCheckInService serviceAt(Instant now) {
        when(eventServiceClient.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER"))
                .thenReturn(new OrganizerEventDetails(EVENT_ID, "PUBLISHED", STARTS_AT));
        when(ticketRepository.findBookingIdByCodeAndEventId(CODE, EVENT_ID))
                .thenReturn(Optional.of(BOOKING_ID));
        Booking booking = new Booking(BOOKING_ID, EVENT_ID, "Customer " + OWNER, 1,
                Booking.Status.CONFIRMED, new BigDecimal("80.00"), STARTS_AT, STARTS_AT.plusMinutes(15));
        when(bookingRepository.findByIdForUpdate(BOOKING_ID)).thenReturn(Optional.of(booking));
        return new TicketCheckInService(eventServiceClient, ticketRepository, bookingRepository,
                new CheckInProperties(Duration.ofHours(4), Duration.ofHours(12)),
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private Ticket ticketWith(TicketStatus status, LocalDateTime checkedInAt) {
        return new Ticket(30L, CODE, BOOKING_ID, EVENT_ID, "Parterre A 1",
                status, STARTS_AT, checkedInAt, null, "Guest One");
    }

    private final AuthenticatedPrincipal organizer = new AuthenticatedPrincipal(OWNER, "ORGANIZER");

    @Test
    void eventIsVerifiedBeforeTheTicketLookupAndTheBookingLockComesBeforeTheEntityLoad() {
        when(ticketRepository.findByCode(CODE)).thenReturn(Optional.of(ticketWith(TicketStatus.VALID, null)));
        TicketCheckInService service = serviceAt(INSIDE_WINDOW);

        CheckInResponse response = service.checkIn(EVENT_ID, CODE, organizer);

        assertThat(response.guestName()).isEqualTo("Guest One");
        assertThat(response.seat()).isEqualTo("Parterre A 1");
        InOrder order = inOrder(eventServiceClient, ticketRepository, bookingRepository);
        order.verify(eventServiceClient).getManagedEvent(EVENT_ID, OWNER, "ORGANIZER");
        order.verify(ticketRepository).findBookingIdByCodeAndEventId(CODE, EVENT_ID);
        order.verify(bookingRepository).findByIdForUpdate(BOOKING_ID);
        order.verify(ticketRepository).findByCode(CODE);
        order.verifyNoMoreInteractions();
    }

    /** N3/N6: when event-service refuses, the ticket table is never read and never written. */
    @Test
    void failingEventVerificationNeverReachesTheTicketTables() {
        when(eventServiceClient.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER"))
                .thenThrow(new EventNotFoundException(EVENT_ID));
        TicketCheckInService service = new TicketCheckInService(eventServiceClient, ticketRepository,
                bookingRepository, new CheckInProperties(Duration.ofHours(4), Duration.ofHours(12)),
                Clock.fixed(INSIDE_WINDOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> service.checkIn(EVENT_ID, CODE, organizer))
                .isInstanceOf(EventNotFoundException.class);
        verifyNoInteractions(ticketRepository, bookingRepository);
    }

    /** The window decision precedes the status dispatch. */
    @Test
    void windowIsCheckedBeforeTheUsedTicketIsRecognisedAsADoubleScan() {
        when(ticketRepository.findByCode(CODE))
                .thenReturn(Optional.of(ticketWith(TicketStatus.USED, STARTS_AT)));
        TicketCheckInService service = serviceAt(OUTSIDE_WINDOW);

        assertThatThrownBy(() -> service.checkIn(EVENT_ID, CODE, organizer))
                .isInstanceOf(CheckInWindowException.class);
    }
}
