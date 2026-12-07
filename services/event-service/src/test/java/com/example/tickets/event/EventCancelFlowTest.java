package com.example.tickets.event;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Cancelling an event on the real H2 / Flyway schema (issue #174, req 3.5, 5.1-5.5, N2/N3) with
 * booking-service stubbed: the event really is CANCELLED in the table with its reason - and stays that
 * way when the refund sweep cannot be reached - while the answer tells the organizer whether the refunds
 * are settled (200) or still in progress (202). The repeat of a half-finished cancellation runs the sweep
 * again, and a cancellation that is already settled does not call booking-service at all, which is what
 * makes a retry cheap and rules out a second refund.
 */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.datasource.url=jdbc:h2:mem:eventcancelflow;DB_CLOSE_DELAY=-1"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EventCancelFlowTest {

    private static final long OWNER = 900401L;
    private static final long OTHER_ORGANIZER = 900402L;
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";
    private static final String REASON = "The venue withdrew after the tour was announced";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventRepository eventRepository;

    @MockitoBean
    private EventCancellationClient bookingClient;

    private MockMvc mockMvc;
    private final List<Long> createdEventIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @AfterEach
    void cleanUp() {
        createdEventIds.forEach(id -> {
            if (eventRepository.existsById(id)) {
                eventRepository.deleteById(id);
            }
        });
        createdEventIds.clear();
    }

    @Test
    void cancel_publishedEvent_returns200CancelsTheEventAndSweepsThatEventOnce() throws Exception {
        Event event = ownedEvent("Cancel Fest", EventStatus.PUBLISHED);
        stubSweep(event.getId(), true);

        mockMvc.perform(cancel(event.getId(), REASON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value(REASON))
                .andExpect(jsonPath("$.refundsPending").value(false));

        Event committed = reload(event.getId());
        assertThat(committed.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(committed.getCancelReason()).isEqualTo(REASON);
        assertThat(committed.isCancellationPending()).as("settled cancellation").isFalse();

        ArgumentCaptor<Long> swept = ArgumentCaptor.forClass(Long.class);
        verify(bookingClient).cancelEvent(swept.capture());
        assertThat(swept.getValue()).isEqualTo(event.getId());
    }

    /**
     * Req 3.5 plus req 5.5: booking-service being down must not undo the cancellation - the event stays
     * out of the catalogue - and the organizer is told 202 with refunds still pending.
     */
    @Test
    void cancel_bookingServiceUnreachable_keepsTheEventCancelledAndReportsRefundsPending() throws Exception {
        Event event = ownedEvent("Stranded Fest", EventStatus.PUBLISHED);
        when(bookingClient.cancelEvent(event.getId()))
                .thenThrow(new BookingServiceUnavailableException("Booking service is unreachable"));

        mockMvc.perform(cancel(event.getId(), REASON))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value(REASON))
                .andExpect(jsonPath("$.refundsPending").value(true));

        Event committed = reload(event.getId());
        assertThat(committed.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(committed.isCancellationPending()).isTrue();

        mockMvc.perform(managementOf(event.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value(REASON))
                .andExpect(jsonPath("$.cancellationPending").value(true));

        mockMvc.perform(get("/api/events/" + event.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Event Not Found"));
    }

    /** An incomplete sweep on booking-service's side has the same consequence as an unreachable one (N3). */
    @Test
    void cancel_incompleteSweep_returns202AndKeepsTheCancellationPending() throws Exception {
        Event event = ownedEvent("Half Done Fest", EventStatus.PUBLISHED);
        stubSweep(event.getId(), false);

        mockMvc.perform(cancel(event.getId(), REASON))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.refundsPending").value(true));

        assertThat(reload(event.getId()).isCancellationPending()).isTrue();
        verify(bookingClient).cancelEvent(event.getId());
    }

    /**
     * Req 5.5: the retry after booking-service recovered finishes the job - the sweep runs again, the
     * flag is cleared and the answer stops saying that refunds are pending.
     */
    @Test
    void cancel_retryAfterBookingServiceRecovered_settlesTheCancellation() throws Exception {
        Event event = ownedEvent("Recovery Fest", EventStatus.PUBLISHED);
        when(bookingClient.cancelEvent(event.getId()))
                .thenThrow(new BookingServiceUnavailableException("Booking service is unreachable"))
                .thenReturn(summary(event.getId(), true));

        mockMvc.perform(cancel(event.getId(), REASON))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.refundsPending").value(true));

        mockMvc.perform(cancel(event.getId(), REASON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundsPending").value(false));

        Event committed = reload(event.getId());
        assertThat(committed.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(committed.isCancellationPending()).isFalse();
        verify(bookingClient, times(2)).cancelEvent(event.getId());
    }

    /**
     * Req 5.5 / N3 on the event-service side: a repeat of a cancellation that is already settled needs no
     * booking-service call at all, so the sweep - and with it every refund - cannot run twice. The reason
     * of the first call is what the repeat keeps reporting.
     */
    @Test
    void cancel_alreadyCancelledAndRefundedEvent_returns200WithoutCallingBookingServiceAgain() throws Exception {
        Event event = ownedEvent("Twice Cancelled Fest", EventStatus.PUBLISHED);
        stubSweep(event.getId(), true);
        mockMvc.perform(cancel(event.getId(), REASON)).andExpect(status().isOk());

        mockMvc.perform(cancel(event.getId(), "A reason supplied the second time"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value("A reason supplied the second time"))
                .andExpect(jsonPath("$.refundsPending").value(false));

        verify(bookingClient, times(1)).cancelEvent(anyLong());
        assertThat(reload(event.getId()).isCancellationPending()).isFalse();
    }

    /** A pending cancellation is retried by the next call and may carry the organizer's newer reason. */
    @Test
    void cancel_pendingCancellationWithANewReason_retriesTheSweepAndUpdatesTheReason() throws Exception {
        Event event = ownedEvent("Second Thought Fest", EventStatus.PUBLISHED);
        stubSweep(event.getId(), false);
        mockMvc.perform(cancel(event.getId(), REASON)).andExpect(status().isAccepted());

        mockMvc.perform(cancel(event.getId(), "Artists cancelled the whole tour"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.cancelReason").value("Artists cancelled the whole tour"));

        Event committed = reload(event.getId());
        assertThat(committed.getCancelReason()).isEqualTo("Artists cancelled the whole tour");
        assertThat(committed.isCancellationPending()).isTrue();
        verify(bookingClient, times(2)).cancelEvent(event.getId());
    }

    @Test
    void cancel_draftEvent_returns409AndLeavesTheDraftAlone() throws Exception {
        Event event = ownedEvent("Draft Fest", EventStatus.DRAFT);

        mockMvc.perform(cancel(event.getId(), REASON))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Illegal Event Status Transition"))
                .andExpect(jsonPath("$.currentStatus").value("DRAFT"))
                .andExpect(jsonPath("$.requestedStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.detail").value(containsString("only PUBLISHED events can be cancelled")));

        assertThat(reload(event.getId()).getStatus()).isEqualTo(EventStatus.DRAFT);
        verify(bookingClient, never()).cancelEvent(anyLong());
    }

    @Test
    void cancel_publishedEventThatAlreadyStarted_returns409AsFinished() throws Exception {
        Event event = ownedEvent("Already Played Fest", EventStatus.PUBLISHED);
        eventRepository.saveAndFlush(withPastStart(event));

        mockMvc.perform(cancel(event.getId(), REASON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.currentStatus").value("FINISHED"))
                .andExpect(jsonPath("$.requestedStatus").value("CANCELLED"));

        verify(bookingClient, never()).cancelEvent(anyLong());
    }

    @Test
    void cancel_blankReason_returns400NamingReasonAndCallsNobody() throws Exception {
        Event event = ownedEvent("No Reason Fest", EventStatus.PUBLISHED);

        mockMvc.perform(cancel(event.getId(), "   "))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.errors.reason").exists())
                .andExpect(jsonPath("$.detail").value(containsString("reason")));

        assertThat(reload(event.getId()).getStatus()).isEqualTo(EventStatus.PUBLISHED);
        verify(bookingClient, never()).cancelEvent(anyLong());
    }

    @Test
    void cancel_eventOfAnotherOrganizer_returns404AndCallsNobody() throws Exception {
        Event event = ownedEvent("Foreign Fest", EventStatus.PUBLISHED);
        event.setOwnerId(OTHER_ORGANIZER);
        eventRepository.saveAndFlush(event);

        mockMvc.perform(cancel(event.getId(), REASON))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Event Not Found"));

        assertThat(reload(event.getId()).getStatus()).isEqualTo(EventStatus.PUBLISHED);
        verify(bookingClient, never()).cancelEvent(anyLong());
    }

    @Test
    void cancel_unknownEvent_returnsTheSame404() throws Exception {
        mockMvc.perform(cancel(999_999L, REASON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Event Not Found"));

        verify(bookingClient, never()).cancelEvent(anyLong());
    }

    private void stubSweep(long eventId, boolean complete) {
        when(bookingClient.cancelEvent(eventId)).thenReturn(summary(eventId, complete));
    }

    private static EventCancellationSummary summary(long eventId, boolean complete) {
        return new EventCancellationSummary(eventId, 1, 2, 0, 0, complete);
    }

    private Event ownedEvent(String name, EventStatus status) {
        Event event = new Event();
        event.setName(name);
        event.setVenue("Arena");
        event.setCity("Warsaw");
        event.setPrice(new BigDecimal("25.00"));
        event.setStartsAt(LocalDateTime.now().plusDays(30).withNano(0));
        event.setStatus(status);
        event.setOwnerId(OWNER);
        event.setAvailableTickets(40);
        event.setSoldTickets(5);
        event.setCancellationPending(false);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    /** Moves an event's start into the past, which is what makes a PUBLISHED row report FINISHED. */
    private static Event withPastStart(Event event) {
        event.setStartsAt(LocalDateTime.now().minusDays(7).withNano(0));
        return event;
    }

    private Event reload(long id) {
        return eventRepository.findById(id).orElseThrow();
    }

    private MockHttpServletRequestBuilder cancel(long id, String reason) {
        return post("/api/events/" + id + "/cancel")
                .header(USER_ID_HEADER, String.valueOf(OWNER))
                .header(USER_ROLE_HEADER, ORGANIZER)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON)
                .content("{\"reason\": \"" + reason + "\"}");
    }

    private MockHttpServletRequestBuilder managementOf(long id) {
        return get("/api/events/" + id + "/management")
                .header(USER_ID_HEADER, String.valueOf(OWNER))
                .header(USER_ROLE_HEADER, ORGANIZER);
    }
}
