package com.example.tickets.event;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class EventControllerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-01T10:00:00Z"), ZoneOffset.UTC);
    private static final LocalDateTime STARTS_IN_FUTURE = LocalDateTime.of(2026, 12, 15, 19, 0);
    private static final LocalDateTime STARTED_IN_PAST = LocalDateTime.of(2025, 6, 15, 19, 0);

    private final EventRepository repository = Mockito.mock(EventRepository.class);
    private final SectorRepository sectorRepository = Mockito.mock(SectorRepository.class);
    private final SeatRepository seatRepository = Mockito.mock(SeatRepository.class);
    private final EventController controller = new EventController(repository, CLOCK, sectorRepository,
            seatRepository, new EventAvailabilityService(seatRepository));
    private final InternalEventController internalController = new InternalEventController(repository,
            new TicketCountService(repository, seatRepository, CLOCK),
            new EventAvailabilityService(seatRepository));

    @Test
    void listEvents_mapsPublicFieldsOfPublishedEvents() {
        when(repository.findPublicEvents()).thenReturn(List.of(
                event(1L, "Rock Fest 2025", "Main Stadium", STARTS_IN_FUTURE, 5000, "50.00", EventStatus.PUBLISHED),
                event(2L, "Jazz Evening", "Blue Note Club", STARTS_IN_FUTURE, 200, "120.00", EventStatus.PUBLISHED),
                event(3L, "Classical Symphony", "Concert Hall", STARTS_IN_FUTURE, 800, "75.50", EventStatus.PUBLISHED)
        ));

        List<EventResponse> events = controller.listEvents();

        assertThat(events).hasSize(3);
        assertThat(events.get(0).id()).isEqualTo(1L);
        assertThat(events.get(0).name()).isEqualTo("Rock Fest 2025");
        assertThat(events.get(0).city()).isEqualTo("Warsaw");
        assertThat(events.get(0).description()).isEqualTo("Open-air rock festival on the main stadium grounds.");
        assertThat(events).allSatisfy(event -> assertThat(event.status()).isEqualTo(EventStatus.PUBLISHED));
        assertThat(events).allSatisfy(event -> assertThat(event.price()).isNotNull());
        assertThat(events.stream().map(EventResponse::price).toList())
                .containsExactly(new BigDecimal("50.00"), new BigDecimal("120.00"), new BigDecimal("75.50"));
    }

    @Test
    void listEvents_neverLoadsDraftOrCancelledRowsFromTheRepository() {
        when(repository.findPublicEvents()).thenReturn(List.of());

        controller.listEvents();

        verify(repository).findPublicEvents();
        verify(repository, Mockito.never()).findAll();
    }

    @Test
    void listEvents_reportsPublishedEventThatStartedAsFinished() {
        when(repository.findPublicEvents()).thenReturn(List.of(
                event(4L, "Harbour Lights", "Old Port Piers", STARTED_IN_PAST, 60, "50.00", EventStatus.PUBLISHED)
        ));

        assertThat(controller.listEvents())
                .singleElement()
                .satisfies(event -> assertThat(event.status()).isEqualTo(EventStatus.FINISHED));
    }

    @Test
    void getEvent_notFound_returns404() {
        when(repository.findPublicById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.getEvent(999))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessage("Event not found for id: 999");

        verify(repository, Mockito.never()).findById(999L);
    }

    @Test
    void getEvent_draftOrCancelledIsFilteredByQuery_andIsReportedLikeAMissingEvent() {
        when(repository.findPublicById(4L)).thenReturn(Optional.empty());
        when(repository.findPublicById(5L)).thenReturn(Optional.empty());
        when(repository.findPublicById(999L)).thenReturn(Optional.empty());

        // The query keeps the row away from the controller, so a draft and a cancelled event are
        // indistinguishable from a missing one down to the message the 404 carries.
        assertThatThrownBy(() -> controller.getEvent(4))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessage("Event not found for id: 4");
        assertThatThrownBy(() -> controller.getEvent(5))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessage("Event not found for id: 5");
        assertThatThrownBy(() -> controller.getEvent(999))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessage("Event not found for id: 999");

        verify(repository, Mockito.never()).findById(Mockito.anyLong());
    }

    @Test
    void getEvent_found_returns200() {
        when(repository.findPublicById(1L)).thenReturn(Optional.of(
                event(1L, "Rock Fest 2025", "Main Stadium", STARTS_IN_FUTURE, 5000, "129.99", EventStatus.PUBLISHED)
        ));

        var result = controller.getEvent(1);

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).isNotNull();
        assertThat(result.getBody().id()).isEqualTo(1L);
        assertThat(result.getBody().name()).isEqualTo("Rock Fest 2025");
        assertThat(result.getBody().venue()).isEqualTo("Main Stadium");
        assertThat(result.getBody().city()).isEqualTo("Warsaw");
        assertThat(result.getBody().description()).isEqualTo("Open-air rock festival on the main stadium grounds.");
        assertThat(result.getBody().status()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(result.getBody().date()).isEqualTo(STARTS_IN_FUTURE.toLocalDate());
        assertThat(result.getBody().availableTickets()).isEqualTo(5000);
        assertThat(result.getBody().price()).isEqualByComparingTo("129.99");
        assertThat(result.getBody().toString()).contains("price=129.99");
    }

    @Test
    void getEvent_startedPublishedEvent_isReportedAsFinishedWithoutPersistingIt() {
        Event started = event(4L, "Harbour Lights", "Old Port Piers", STARTED_IN_PAST, 60, "50.00", EventStatus.PUBLISHED);
        when(repository.findPublicById(4L)).thenReturn(Optional.of(started));

        var result = controller.getEvent(4);

        assertThat(result.getBody().status()).isEqualTo(EventStatus.FINISHED);
        assertThat(started.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        verify(repository, Mockito.never()).save(Mockito.any());
    }

    @Test
    void reserveTickets_success_returns201() {
        Event eventBefore = event(1L, "Rock Fest 2025", "Main Stadium", STARTS_IN_FUTURE, 5000, "50.00", EventStatus.PUBLISHED);
        Event eventAfter = event(1L, "Rock Fest 2025", "Main Stadium", STARTS_IN_FUTURE, 4998, "50.00", EventStatus.PUBLISHED);

        when(repository.findById(1L)).thenReturn(Optional.of(eventBefore), Optional.of(eventAfter));
        when(repository.decreaseAvailableTickets(1L, 2)).thenReturn(1);

        var result = internalController.reserveTickets(1L, new EventReservationRequest(2));

        assertThat(result.getStatusCode().value()).isEqualTo(201);
        assertThat(result.getBody().ticketsReserved()).isEqualTo(2);
        assertThat(result.getBody().availableTickets()).isEqualTo(4998);
    }

    @Test
    void reserveTickets_eventNotFound_throws404() {
        when(repository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> internalController.reserveTickets(999L, new EventReservationRequest(2)))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessage("Event not found for id: 999");
    }

    @Test
    void reserveTickets_notEnoughTickets_throws409() {
        Event event = event(1L, "Rock Fest 2025", "Main Stadium", STARTS_IN_FUTURE, 5, "50.00", EventStatus.PUBLISHED);

        when(repository.findById(1L)).thenReturn(Optional.of(event));
        when(repository.decreaseAvailableTickets(1L, 10)).thenReturn(0);

        assertThatExceptionOfType(NotEnoughTicketsException.class)
                .isThrownBy(() -> internalController.reserveTickets(1L, new EventReservationRequest(10)))
                .satisfies(ex -> assertThat(ex.getStatusCode().value()).isEqualTo(409));

        verify(repository).decreaseAvailableTickets(1L, 10);
    }

    @Test
    void reserveTickets_draft_throws415AndLeavesTicketsUntouched() {
        assertNotReservable(event(4L, "Studio Sessions", "Basement Studio", STARTS_IN_FUTURE, 40, "50.00", EventStatus.DRAFT));
    }

    @Test
    void reserveTickets_cancelled_throws415AndLeavesTicketsUntouched() {
        assertNotReservable(event(5L, "Opera Gala", "Grand Theatre", STARTS_IN_FUTURE, 120, "50.00", EventStatus.CANCELLED));
    }

    @Test
    void reserveTickets_publishedButAlreadyStarted_throws415AndLeavesTicketsUntouched() {
        assertNotReservable(event(6L, "Harbour Lights", "Old Port Piers", STARTED_IN_PAST, 60, "50.00", EventStatus.PUBLISHED));
    }

    @Test
    void reserveTickets_storedAsFinished_throws415AndLeavesTicketsUntouched() {
        assertNotReservable(event(7L, "Archive Night", "Old Hall", STARTS_IN_FUTURE, 60, "50.00", EventStatus.FINISHED));
    }

    @Test
    void reserveTickets_notReservable_returns415ProblemDetail() throws Exception {
        Event cancelled = event(5L, "Opera Gala", "Grand Theatre", STARTS_IN_FUTURE, 120, "50.00", EventStatus.CANCELLED);
        when(repository.findById(5L)).thenReturn(Optional.of(cancelled));

        mockMvc().perform(post("/internal/events/5/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "tickets": 2
                                }
                                """))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.title").value("Event Not Reservable"))
                .andExpect(jsonPath("$.detail").value("Event 5 is not reservable; only published events that have not started can be reserved"));

        verify(repository, Mockito.never()).decreaseAvailableTickets(Mockito.anyLong(), Mockito.anyInt());
    }

    @Test
    void releaseTickets_success_returns204AndIncreasesAvailability() {
        Event event = event(1L, "Rock Fest 2025", "Main Stadium", STARTS_IN_FUTURE, 4998, "50.00", EventStatus.PUBLISHED);

        when(repository.findById(1L)).thenReturn(Optional.of(event));
        when(repository.increaseAvailableTickets(1L, 2)).thenReturn(1);

        var result = internalController.releaseTickets(1L, new TicketReleaseRequest(2));

        assertThat(result.getStatusCode().value()).isEqualTo(204);
        verify(repository).increaseAvailableTickets(1L, 2);
    }

    @Test
    void releaseTickets_cancelledEvent_stillReleasesTicketsForTheRefund() {
        Event cancelled = event(5L, "Opera Gala", "Grand Theatre", STARTS_IN_FUTURE, 118, "50.00", EventStatus.CANCELLED);

        when(repository.findById(5L)).thenReturn(Optional.of(cancelled));
        when(repository.increaseAvailableTickets(5L, 2)).thenReturn(1);

        var result = internalController.releaseTickets(5L, new TicketReleaseRequest(2));

        assertThat(result.getStatusCode().value()).isEqualTo(204);
        verify(repository).increaseAvailableTickets(5L, 2);
    }

    @Test
    void releaseTickets_eventNotFound_throws404() {
        when(repository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> internalController.releaseTickets(999L, new TicketReleaseRequest(2)))
                .isInstanceOf(EventNotFoundException.class)
                .hasMessage("Event not found for id: 999");

        verify(repository, Mockito.never()).increaseAvailableTickets(Mockito.anyLong(), Mockito.anyInt());
    }

    @Test
    void reserveTickets_validRequest_returns201WithReservationSummary() throws Exception {
        Event eventBefore = event(1L, "Rock Fest 2025", "Main Stadium", STARTS_IN_FUTURE, 5000, "50.00", EventStatus.PUBLISHED);
        Event eventAfter = event(1L, "Rock Fest 2025", "Main Stadium", STARTS_IN_FUTURE, 4998, "50.00", EventStatus.PUBLISHED);

        when(repository.findById(1L)).thenReturn(Optional.of(eventBefore)).thenReturn(Optional.of(eventAfter));
        when(repository.decreaseAvailableTickets(1L, 2)).thenReturn(1);

        mockMvc().perform(post("/internal/events/1/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "tickets": 2
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ticketsReserved").value(2))
                .andExpect(jsonPath("$.availableTickets").value(4998));

        verify(repository).decreaseAvailableTickets(1L, 2);
    }

    @Test
    void reserveTickets_zeroTickets_returns400AndLeavesAvailabilityUntouched() throws Exception {
        assertRejectedReservation("""
                {
                    "tickets": 0
                }
                """);
    }

    @Test
    void reserveTickets_negativeTickets_returns400AndLeavesAvailabilityUntouched() throws Exception {
        assertRejectedReservation("""
                {
                    "tickets": -3
                }
                """);
    }

    @Test
    void reserveTickets_missingTickets_returns400AndLeavesAvailabilityUntouched() throws Exception {
        assertRejectedReservation("""
                {
                }
                """);
    }

    private void assertRejectedReservation(String requestBody) throws Exception {
        mockMvc().perform(post("/internal/events/1/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Bad Request"));

        Mockito.verify(repository, Mockito.never()).decreaseAvailableTickets(Mockito.anyLong(), Mockito.anyInt());
    }

    private void assertNotReservable(Event event) {
        when(repository.findById(event.getId())).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> internalController.reserveTickets(event.getId(), new EventReservationRequest(2)))
                .isInstanceOf(EventNotReservableException.class)
                .hasMessage("Event " + event.getId()
                        + " is not reservable; only published events that have not started can be reserved");

        verify(repository, Mockito.never()).decreaseAvailableTickets(Mockito.anyLong(), Mockito.anyInt());
    }

    private static Event event(long id, String name, String venue, LocalDateTime startsAt, int availableTickets,
                               String price, EventStatus status) {
        Event event = new Event(id, name, venue, startsAt.toLocalDate(), availableTickets, new BigDecimal(price));
        event.setCity("Warsaw");
        event.setDescription("Open-air rock festival on the main stadium grounds.");
        event.setStartsAt(startsAt);
        event.setStatus(status);
        return event;
    }

    private MockMvc mockMvc() {
        return MockMvcBuilders.standaloneSetup(controller, internalController)
                .setControllerAdvice(new EventExceptionHandler())
                .build();
    }
}
