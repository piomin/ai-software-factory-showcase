package com.example.tickets.booking;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Ticket issuance (req 2.1, 2.2, 2.5, #230): one VALID ticket per booked seat or per admission, each
 * with its own random code, and never a second set for a booking that already has tickets. The
 * booking's own seat rows decide the shape, so no event data is read (N2).
 */
@ExtendWith(MockitoExtension.class)
class TicketIssuerTest {

    private static final long BOOKING_ID = 77L;
    private static final long EVENT_ID = 500L;
    private static final String GUEST = "Ada Lovelace";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 1, 1, 10, 0);

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);

    @Mock
    private TicketRepository ticketRepository;

    @Mock
    private BookingSeatRepository bookingSeatRepository;

    private TicketIssuer issuer() {
        return new TicketIssuer(ticketRepository, bookingSeatRepository, new TicketCodeGenerator(), clock);
    }

    private Booking booking(long id, Integer tickets) {
        return new Booking(id, EVENT_ID, "Customer", tickets, Booking.Status.CONFIRMED,
                new BigDecimal("85.00"), NOW, NOW.plusMinutes(15));
    }

    private void givenSeatRows() {
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(BOOKING_ID)).thenReturn(List.of(
                new BookingSeat(11L, BOOKING_ID, 501L, "Parterre", "A", 1, new BigDecimal("40.00"), "hold-7d"),
                new BookingSeat(12L, BOOKING_ID, 502L, "Parterre", "B", 7, new BigDecimal("45.00"), "hold-7d")));
    }

    private void givenNoSeatRows() {
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(BOOKING_ID)).thenReturn(List.of());
    }

    private void givenSaveReturnsTheTickets() {
        when(ticketRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void issueTickets_seatBooking_createsOneValidTicketPerSeatWithDistinctCodes() {
        when(ticketRepository.existsByBookingId(BOOKING_ID)).thenReturn(false);
        givenSeatRows();
        givenSaveReturnsTheTickets();

        List<Ticket> issued = issuer().issueTickets(booking(BOOKING_ID, 2), GUEST);

        assertThat(issued).hasSize(2);
        assertThat(issued).allSatisfy(ticket -> {
            assertThat(ticket.getId()).isNull();
            assertThat(ticket.getStatus()).isEqualTo(TicketStatus.VALID);
            assertThat(ticket.getBookingId()).isEqualTo(BOOKING_ID);
            assertThat(ticket.getEventId()).isEqualTo(EVENT_ID);
            assertThat(ticket.getGuestName()).isEqualTo(GUEST);
            assertThat(ticket.getIssuedAt()).isEqualTo(NOW);
            assertThat(ticket.getCheckedInAt()).isNull();
            assertThat(ticket.getCheckedInBy()).isNull();
            assertThat(ticket.getCode()).hasSize(TicketCodeGenerator.CODE_LENGTH);
        });
        assertThat(issued).extracting(Ticket::getSeatLabel).containsExactly("Parterre A 1", "Parterre B 7");
        assertThat(issued).extracting(Ticket::getCode).doesNotHaveDuplicates();
        verify(ticketRepository).saveAll(any());
    }

    @Test
    void issueTickets_countBasedBooking_createsOneTicketPerAdmissionWithoutSeatLabel() {
        when(ticketRepository.existsByBookingId(BOOKING_ID)).thenReturn(false);
        givenNoSeatRows();
        givenSaveReturnsTheTickets();

        List<Ticket> issued = issuer().issueTickets(booking(BOOKING_ID, 3), GUEST);

        assertThat(issued).hasSize(3)
                .allSatisfy(ticket -> assertThat(ticket.getSeatLabel()).isNull());
        assertThat(issued).extracting(Ticket::getCode).doesNotHaveDuplicates();
    }

    /**
     * Negative case and the idempotency rule (req 2.5): a booking that already owns tickets is left
     * untouched, even when the payment flow calls issuance again, so a retry cannot print a second set.
     */
    @Test
    void issueTickets_bookingThatAlreadyHasTickets_createsNothingEvenWhenCalledAgain() {
        when(ticketRepository.existsByBookingId(BOOKING_ID)).thenReturn(true);

        TicketIssuer issuer = issuer();
        assertThat(issuer.issueTickets(booking(BOOKING_ID, 2), GUEST)).isEmpty();
        assertThat(issuer.issueTickets(booking(BOOKING_ID, 2), GUEST)).isEmpty();

        verify(ticketRepository, never()).saveAll(any());
        verifyNoInteractions(bookingSeatRepository);
    }

    /**
     * Negative case (req 2.2): the guest name is stored on the ticket but can never become part of its
     * code, because the code is what holders show at the gate.
     */
    @Test
    void issueTickets_guestNameNeverBecomesPartOfTheCode() {
        when(ticketRepository.existsByBookingId(BOOKING_ID)).thenReturn(false);
        givenNoSeatRows();
        givenSaveReturnsTheTickets();

        List<Ticket> issued = issuer().issueTickets(booking(BOOKING_ID, 4), "ada.lovelace@example.com");

        assertThat(issued).hasSize(4).allSatisfy(ticket -> {
            assertThat(ticket.getGuestName()).isEqualTo("ada.lovelace@example.com");
            assertThat(ticket.getCode())
                    .matches("^[A-Za-z0-9_-]+$")
                    .doesNotContain("@", ".", "lovelace", "example");
        });
    }

    /**
     * Negative case: a booking with neither seat rows nor a ticket count has nothing to issue - the
     * issuer must not invent an admission out of a null count.
     */
    @Test
    void issueTickets_bookingWithoutSeatsAndWithoutCount_issuesNothing() {
        long otherBooking = 99L;
        when(ticketRepository.existsByBookingId(otherBooking)).thenReturn(false);
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(otherBooking)).thenReturn(List.of());

        assertThat(issuer().issueTickets(booking(otherBooking, null), GUEST)).isEmpty();

        verify(ticketRepository, never()).saveAll(any());
    }
}
