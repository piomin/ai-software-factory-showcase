package com.example.tickets.event;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The row-count guards of the ticket-count path (issue #238): the pool is only sold when the seating plan
 * can seat the tickets, and it is only given back when a seat actually came free. The service methods are
 * transactional, so the {@code throw} asserted here is what undoes the statement that already ran - the
 * committed end state of those cases is covered against a real database in
 * {@link MixedHoldAndCountReservationTest}.
 */
class TicketCountServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-01T10:00:00Z"), ZoneOffset.UTC);
    private static final LocalDateTime STARTS_IN_FUTURE = LocalDateTime.of(2026, 12, 15, 19, 0);
    private static final LocalDateTime STARTED_IN_PAST = LocalDateTime.of(2025, 6, 15, 19, 0);
    private static final long EVENT_ID = 1L;

    private final EventRepository eventRepository = mock(EventRepository.class);
    private final SeatRepository seatRepository = mock(SeatRepository.class);
    private final TicketCountService service = new TicketCountService(eventRepository, seatRepository, CLOCK);

    @Test
    void reserveTickets_movesCountersAndSeatsOfThePlanTogether() {
        givenPublishedEvent(10);
        when(eventRepository.decreaseAvailableTickets(EVENT_ID, 3)).thenReturn(1);
        when(seatRepository.claimFreeSeatsWithoutHold(EVENT_ID, 3)).thenReturn(3);

        service.reserveTickets(EVENT_ID, 3);

        verify(eventRepository).decreaseAvailableTickets(EVENT_ID, 3);
        verify(seatRepository).claimFreeSeatsWithoutHold(EVENT_ID, 3);
    }

    @Test
    void reserveTickets_refusesWhenThePlanCannotSeatWhatThePoolSold() {
        givenPublishedEvent(10);
        when(eventRepository.decreaseAvailableTickets(EVENT_ID, 5)).thenReturn(1);
        when(seatRepository.claimFreeSeatsWithoutHold(EVENT_ID, 5)).thenReturn(2);
        when(seatRepository.existsByEventId(EVENT_ID)).thenReturn(true);

        assertThatExceptionOfType(NotEnoughTicketsException.class)
                .isThrownBy(() -> service.reserveTickets(EVENT_ID, 5))
                .satisfies(ex -> assertThat(ex.getStatusCode().value()).isEqualTo(409))
                .withMessageContaining("Requested: 5, Available: 2");
    }

    @Test
    void reserveTickets_worksOnTheCountersAloneWhenTheEventHasNoPlan() {
        givenPublishedEvent(10);
        when(eventRepository.decreaseAvailableTickets(EVENT_ID, 4)).thenReturn(1);
        when(seatRepository.claimFreeSeatsWithoutHold(EVENT_ID, 4)).thenReturn(0);
        when(seatRepository.existsByEventId(EVENT_ID)).thenReturn(false);

        service.reserveTickets(EVENT_ID, 4);

        verify(eventRepository).decreaseAvailableTickets(EVENT_ID, 4);
    }

    @Test
    void reserveTickets_refusesAnEventThatIsNotOnSaleBeforeAnythingMoves() {
        when(eventRepository.findById(EVENT_ID)).thenReturn(Optional.of(event(STARTED_IN_PAST, 10)));

        assertThatExceptionOfType(EventNotReservableException.class)
                .isThrownBy(() -> service.reserveTickets(EVENT_ID, 2));

        verify(eventRepository, never()).decreaseAvailableTickets(anyLong(), anyInt());
        verifyNoInteractions(seatRepository);
    }

    @Test
    void reserveTickets_refusesWhenThePoolIsTooSmallAndTouchesNoSeat() {
        givenPublishedEvent(2);
        when(eventRepository.decreaseAvailableTickets(EVENT_ID, 3)).thenReturn(0);

        assertThatExceptionOfType(NotEnoughTicketsException.class)
                .isThrownBy(() -> service.reserveTickets(EVENT_ID, 3));

        verifyNoInteractions(seatRepository);
    }

    @Test
    void reserveTickets_refusesAnUnknownEvent() {
        when(eventRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.reserveTickets(999L, 2))
                .isInstanceOf(EventNotFoundException.class);

        verify(eventRepository, never()).decreaseAvailableTickets(anyLong(), anyInt());
    }

    @Test
    void releaseTickets_creditsExactlyTheSeatsItFreed() {
        givenExistingEvent();
        when(seatRepository.releaseHeldSeatsWithoutHold(EVENT_ID, 5)).thenReturn(4);

        service.releaseTickets(EVENT_ID, 5);

        verify(eventRepository).increaseAvailableTickets(EVENT_ID, 4);
        verify(seatRepository, never()).existsByEventId(anyLong());
    }

    @Test
    void releaseTickets_creditsNothingWhenNoSeatOfThePlanCameFree() {
        givenExistingEvent();
        when(seatRepository.releaseHeldSeatsWithoutHold(EVENT_ID, 3)).thenReturn(0);
        when(seatRepository.existsByEventId(EVENT_ID)).thenReturn(true);

        service.releaseTickets(EVENT_ID, 3);

        verify(eventRepository, never()).increaseAvailableTickets(anyLong(), anyInt());
    }

    @Test
    void releaseTickets_givesTheWholeRequestedAmountBackWithoutAPlan() {
        givenExistingEvent();
        when(seatRepository.releaseHeldSeatsWithoutHold(EVENT_ID, 3)).thenReturn(0);
        when(seatRepository.existsByEventId(EVENT_ID)).thenReturn(false);

        service.releaseTickets(EVENT_ID, 3);

        verify(eventRepository).increaseAvailableTickets(EVENT_ID, 3);
    }

    @Test
    void releaseTickets_refusesAnUnknownEventAndCreditsNothing() {
        when(eventRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.releaseTickets(999L, 2))
                .isInstanceOf(EventNotFoundException.class);

        verify(eventRepository, never()).increaseAvailableTickets(anyLong(), anyInt());
    }

    private void givenPublishedEvent(int availableTickets) {
        when(eventRepository.findById(EVENT_ID)).thenReturn(Optional.of(event(STARTS_IN_FUTURE, availableTickets)));
    }

    private void givenExistingEvent() {
        when(eventRepository.findById(EVENT_ID)).thenReturn(Optional.of(event(STARTS_IN_FUTURE, 10)));
    }

    private static Event event(LocalDateTime startsAt, int availableTickets) {
        Event event = new Event(EVENT_ID, "Seat Fest", "Hall", startsAt.toLocalDate(), availableTickets,
                new BigDecimal("10.00"));
        event.setStartsAt(startsAt);
        event.setStatus(EventStatus.PUBLISHED);
        return event;
    }
}
