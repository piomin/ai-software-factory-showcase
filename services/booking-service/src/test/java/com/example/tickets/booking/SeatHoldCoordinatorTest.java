package com.example.tickets.booking;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The one rule {@link SeatHoldCoordinator} owns (#156): a booking that carries a seat hold is
 * released and sold by that hold reference, a booking that does not - one made by ticket count
 * before seats existed, assumption 5 - keeps using the ticket counter. Nothing but this service's
 * own seat rows is read, so the choice never depends on event data (N2).
 */
@ExtendWith(MockitoExtension.class)
class SeatHoldCoordinatorTest {

    private static final long EVENT_ID = 500L;
    private static final String HOLD_ID = "hold-8a";

    @Mock
    private BookingSeatRepository bookingSeatRepository;

    @Mock
    private EventServiceClient eventServiceClient;

    @InjectMocks
    private SeatHoldCoordinator coordinator;

    private Booking booking(long id, int tickets) {
        return new Booking(id, EVENT_ID, "Customer", tickets, Booking.Status.PENDING_PAYMENT,
                new BigDecimal("85.00"), null, null);
    }

    @Test
    void release_bookingWithSeatHold_releasesThoseSeats() {
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(1L)).thenReturn(List.of(
                new BookingSeat(11L, 1L, 501L, "Parterre", "A", 1, new BigDecimal("40.00"), HOLD_ID),
                new BookingSeat(12L, 1L, 502L, "Parterre", "A", 2, new BigDecimal("45.00"), HOLD_ID)));

        coordinator.release(booking(1L, 2));

        verify(eventServiceClient).releaseSeats(EVENT_ID, HOLD_ID);
        verify(eventServiceClient, never()).releaseTickets(anyLong(), anyInt());
    }

    @Test
    void release_bookingWithoutSeatRows_fallsBackToTheTicketCounter() {
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(2L)).thenReturn(List.of());

        coordinator.release(booking(2L, 3));

        verify(eventServiceClient).releaseTickets(EVENT_ID, 3);
        verify(eventServiceClient, never()).releaseSeats(anyLong(), anyString());
    }

    @Test
    void sell_bookingWithSeatHold_sellsThoseSeats() {
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(3L)).thenReturn(List.of(
                new BookingSeat(13L, 3L, 503L, "Parterre", "B", 4, new BigDecimal("85.00"), HOLD_ID)));

        coordinator.sell(booking(3L, 1));

        verify(eventServiceClient).sellSeats(EVENT_ID, HOLD_ID);
    }

    /**
     * A ticket-count reservation has no seat to sell: its counter was already moved when the
     * reservation was taken, so a successful payment must not call event-service at all.
     */
    @Test
    void sell_bookingWithoutSeatRows_doesNotCallEventService() {
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(4L)).thenReturn(List.of());

        coordinator.sell(booking(4L, 2));

        verifyNoInteractions(eventServiceClient);
    }

    @Test
    void holdReferenceOf_readsTheHoldFromTheBookedSeats() {
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(5L)).thenReturn(List.of(
                new BookingSeat(15L, 5L, 505L, "Parterre", "C", 1, new BigDecimal("85.00"), HOLD_ID)));

        assertThat(coordinator.holdReferenceOf(booking(5L, 1))).isEqualTo(HOLD_ID);
    }

    @Test
    void holdReferenceOf_ticketOnlyBooking_isNull() {
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(6L)).thenReturn(List.of());

        assertThat(coordinator.holdReferenceOf(booking(6L, 1))).isNull();
    }
}
