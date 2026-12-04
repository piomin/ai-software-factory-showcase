package com.example.tickets.event;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EventControllerTest {

    private final EventRepository repository = Mockito.mock(EventRepository.class);
    private final EventController controller = new EventController(repository);

    @Test
    void listEvents_returnsThreeEvents() {
        when(repository.findAll()).thenReturn(List.of(
                new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 5000, new BigDecimal("50.00")),
                new Event(2L, "Jazz Evening", "Blue Note Club", LocalDate.of(2025, 7, 20), 200, new BigDecimal("120.00")),
                new Event(3L, "Classical Symphony", "Concert Hall", LocalDate.of(2025, 8, 10), 800, new BigDecimal("75.50"))
        ));

        List<EventResponse> events = controller.listEvents();

        assertThat(events).hasSize(3);
        assertThat(events.get(0).id()).isEqualTo(1L);
        assertThat(events.get(0).name()).isEqualTo("Rock Fest 2025");
        assertThat(events).allSatisfy(event -> assertThat(event.price()).isNotNull());
        assertThat(events.stream().map(EventResponse::price).toList())
                .containsExactly(new BigDecimal("50.00"), new BigDecimal("120.00"), new BigDecimal("75.50"));
    }

    @Test
    void getEvent_notFound_returns404() {
        when(repository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.getEvent(999))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessage("Event not found for id: 999");
    }

    @Test
    void getEvent_found_returns200() {
        when(repository.findById(1L)).thenReturn(java.util.Optional.of(
                new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 5000, new BigDecimal("129.99"))
        ));

        var result = controller.getEvent(1);

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).isNotNull();
        assertThat(result.getBody().id()).isEqualTo(1L);
        assertThat(result.getBody().name()).isEqualTo("Rock Fest 2025");
        assertThat(result.getBody().venue()).isEqualTo("Main Stadium");
        assertThat(result.getBody().date()).isEqualTo(LocalDate.of(2025, 6, 15));
        assertThat(result.getBody().availableTickets()).isEqualTo(5000);
        assertThat(result.getBody().price()).isEqualByComparingTo("129.99");
        assertThat(result.getBody().toString()).contains("price=129.99");
    }

    @Test
    void reserveTickets_success_returns201() {
        Event eventBefore = new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 5000);
        Event eventAfter = new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 4998);
        
        when(repository.findById(1L)).thenReturn(Optional.of(eventBefore), Optional.of(eventAfter));
        when(repository.decreaseAvailableTickets(1L, 2)).thenReturn(1);

        var result = controller.reserveTickets(1L, new EventReservationRequest(2));

        assertThat(result.getStatusCode().value()).isEqualTo(201);
        assertThat(result.getBody().ticketsReserved()).isEqualTo(2);
        assertThat(result.getBody().availableTickets()).isEqualTo(4998);
    }

    @Test
    void reserveTickets_eventNotFound_throws404() {
        when(repository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.reserveTickets(999L, new EventReservationRequest(2)))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessage("Event not found for id: 999");
    }

    @Test
    void reserveTickets_notEnoughTickets_throws409() {
        Event event = new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 5);
        
        when(repository.findById(1L)).thenReturn(Optional.of(event));
        when(repository.decreaseAvailableTickets(1L, 10)).thenReturn(0);

        assertThatExceptionOfType(NotEnoughTicketsException.class)
                .isThrownBy(() -> controller.reserveTickets(1L, new EventReservationRequest(10)))
                .satisfies(ex -> assertThat(ex.getStatusCode().value()).isEqualTo(409));

        verify(repository).decreaseAvailableTickets(1L, 10);
    }

    @Test
    void releaseTickets_success_returns204AndIncreasesAvailability() {
        Event event = new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 4998);

        when(repository.findById(1L)).thenReturn(Optional.of(event));
        when(repository.increaseAvailableTickets(1L, 2)).thenReturn(1);

        var result = controller.releaseTickets(1L, new TicketReleaseRequest(2));

        assertThat(result.getStatusCode().value()).isEqualTo(204);
        verify(repository).increaseAvailableTickets(1L, 2);
    }

    @Test
    void releaseTickets_eventNotFound_throws404() {
        when(repository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.releaseTickets(999L, new TicketReleaseRequest(2)))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessage("Event not found for id: 999");

        verify(repository, Mockito.never()).increaseAvailableTickets(Mockito.anyLong(), Mockito.anyInt());
    }
}