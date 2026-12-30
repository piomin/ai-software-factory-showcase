package com.example.tickets.event;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Organizer event creation through {@code POST /api/events} (issue #149, req 1.3/1.4, 2.1-2.4, 3.2)
 * and publishing through {@code POST /api/events/{id}/publish} (issue #163, req 3.3-3.6, 4.3):
 * identity comes from the gateway headers only, the role guard answers 401/403 as Problem Details,
 * every constraint violation names its field, and a rejected status transition answers 409 naming
 * both statuses. The real {@link EventService} and the real {@link EventStatusGuard} are imported so
 * the future-start check and the transition table run against a fixed clock; only the repositories
 * are mocked.
 */
@WebMvcTest({EventManagementController.class, EventController.class})
@Import({IdentityConfiguration.class, EventService.class, EventStatusGuard.class, EventCancellationService.class})
class EventManagementControllerTest {

    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";
    private static final String CUSTOMER = "CUSTOMER";
    private static final Instant FIXED_INSTANT = Instant.parse("2026-01-01T10:00:00Z");
    private static final ZoneId FIXED_ZONE = TimeConfiguration.EVENT_ZONE;
    private static final long EVENT_ID = 11L;
    private static final LocalDateTime FUTURE_START = LocalDateTime.of(2026, 5, 20, 19, 0);
    private static final LocalDateTime PAST_START = LocalDateTime.of(2020, 5, 20, 19, 0);
    /** The instant of the fixed clock below, as the service under test sees it in {@link #FIXED_ZONE}. */
    private static final LocalDateTime FIXED_NOW = LocalDateTime.ofInstant(FIXED_INSTANT, FIXED_ZONE);
    private static final String VALID_BODY = """
            {
                "name": "Rock Fest 2026",
                "description": "Three days of rock at the stadium",
                "venue": "Main Stadium",
                "city": "Warsaw",
                "startsAt": "2026-05-20T19:00:00",
                "price": 149.99,
                "capacity": 100
            }
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventRepository eventRepository;

    @MockitoBean
    private SectorRepository sectorRepository;

    @MockitoBean
    private SeatRepository seatRepository;

    @MockitoBean
    private SeatHoldRepository seatHoldRepository;

    @MockitoBean
    private EventAvailabilityService availabilityService;

    @MockitoBean
    private EventCancellationClient bookingClient;

    @MockitoBean
    private TicketCountService ticketCountService;

    @TestConfiguration
    static class FixedClockConfiguration {

        @Bean
        Clock clock() {
            return Clock.fixed(FIXED_INSTANT, FIXED_ZONE);
        }
    }

    @Test
    void createDraft_organizerHeadersAndValidBody_returns201WithDraftOwnedByCaller() throws Exception {
        stubSaveWithId(10L);

        mockMvc.perform(organizer(VALID_BODY))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/events/10"))
                .andExpect(jsonPath("$.id").value(10))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.ownerId").value(7))
                .andExpect(jsonPath("$.availableTickets").value(100))
                .andExpect(jsonPath("$.cancellationPending").value(false))
                .andExpect(jsonPath("$.name").value("Rock Fest 2026"))
                .andExpect(jsonPath("$.description").value("Three days of rock at the stadium"))
                .andExpect(jsonPath("$.venue").value("Main Stadium"))
                .andExpect(jsonPath("$.city").value("Warsaw"))
                .andExpect(jsonPath("$.startsAt").value("2026-05-20T19:00:00"))
                .andExpect(jsonPath("$.price").value(149.99));

        Event persisted = capturedSavedEvent();
        assertThat(persisted.getId()).isEqualTo(10L);
        assertThat(persisted.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(persisted.getOwnerId()).isEqualTo(7L);
        assertThat(persisted.getAvailableTickets()).isEqualTo(100);
        assertThat(persisted.isCancellationPending()).isFalse();
        assertThat(persisted.getPrice()).isEqualByComparingTo(new BigDecimal("149.99"));
        assertThat(persisted.getName()).isEqualTo("Rock Fest 2026");
        assertThat(persisted.getCity()).isEqualTo("Warsaw");
        assertThat(persisted.getVenue()).isEqualTo("Main Stadium");
        assertThat(persisted.getDate()).isEqualTo(LocalDate.of(2026, 5, 20));
    }

    @Test
    void createDraft_blankName_returns400NamingName() throws Exception {
        assertFieldRejected(body("\"\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-05-20T19:00:00\"", "149.99", "100"), "name");
    }

    @Test
    void createDraft_nameLongerThan200_returns400NamingName() throws Exception {
        assertFieldRejected(body("\"" + "R".repeat(201) + "\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-05-20T19:00:00\"", "149.99", "100"), "name");
    }

    @Test
    void createDraft_descriptionLongerThan4000_returns400NamingDescription() throws Exception {
        assertFieldRejected(body("\"Rock Fest 2026\"", "\"" + "d".repeat(4001) + "\"", "\"Main Stadium\"",
                "\"Warsaw\"", "\"2026-05-20T19:00:00\"", "149.99", "100"), "description");
    }

    @Test
    void createDraft_blankVenue_returns400NamingVenue() throws Exception {
        assertFieldRejected(body("\"Rock Fest 2026\"", "null", "\"\"", "\"Warsaw\"",
                "\"2026-05-20T19:00:00\"", "149.99", "100"), "venue");
    }

    @Test
    void createDraft_blankCity_returns400NamingCity() throws Exception {
        assertFieldRejected(body("\"Rock Fest 2026\"", "null", "\"Main Stadium\"", " \" \"",
                "\"2026-05-20T19:00:00\"", "149.99", "100"), "city");
    }

    @Test
    void createDraft_missingStartsAt_returns400NamingStartsAt() throws Exception {
        assertFieldRejected(body("\"Rock Fest 2026\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "null", "149.99", "100"), "startsAt");
    }

    @Test
    void createDraft_negativePrice_returns400NamingPrice() throws Exception {
        assertFieldRejected(body("\"Rock Fest 2026\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-05-20T19:00:00\"", "-0.01", "100"), "price");
    }

    @Test
    void createDraft_capacityBelowOne_returns400NamingCapacity() throws Exception {
        assertFieldRejected(body("\"Rock Fest 2026\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-05-20T19:00:00\"", "149.99", "0"), "capacity");
    }

    @Test
    void createDraft_priceAtZeroIsAccepted() throws Exception {
        stubSaveWithId(11L);
        String free = body("\"Free Jazz\"", "null", "\"Blue Note Club\"", "\"Krakow\"",
                "\"2026-05-20T19:00:00\"", "0.00", "50");

        mockMvc.perform(organizer(free))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.price").value(0.00))
                .andExpect(jsonPath("$.availableTickets").value(50));
    }

    @Test
    void createDraft_startsAtInThePast_returns400NamingStartsAt() throws Exception {
        assertFieldRejected(body("\"Rock Fest 2020\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2020-05-20T19:00:00\"", "149.99", "100"), "startsAt");
    }

    @Test
    void createDraft_startsAtExactlyNow_returns400NamingStartsAt() throws Exception {
        assertFieldRejected(body("\"Rock Fest Today\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-01-01T11:00:00\"", "149.99", "100"), "startsAt");
    }

    @Test
    void createDraft_customerRole_returns403AndSavesNothing() throws Exception {
        mockMvc.perform(json(VALID_BODY).header(USER_ID_HEADER, "7").header(USER_ROLE_HEADER, CUSTOMER))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.requiredRole").value(ORGANIZER));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void createDraft_missingRoleHeader_returns403AndSavesNothing() throws Exception {
        mockMvc.perform(json(VALID_BODY).header(USER_ID_HEADER, "7"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));

        verify(eventRepository, never()).save(any(Event.class));
    }

    @Test
    void createDraft_missingIdentityHeader_returns401AndSavesNothing() throws Exception {
        mockMvc.perform(json(VALID_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"));

        verify(eventRepository, never()).save(any(Event.class));
    }

    @Test
    void createDraft_blankIdentityHeader_returns401() throws Exception {
        mockMvc.perform(json(VALID_BODY).header(USER_ID_HEADER, "   ").header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        verify(eventRepository, never()).save(any(Event.class));
    }

    @Test
    void createDraft_nonNumericIdentityHeader_returns401WithoutEchoingTheValue() throws Exception {
        String body = mockMvc.perform(json(VALID_BODY).header(USER_ID_HEADER, "attacker").header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("attacker");
        verify(eventRepository, never()).save(any(Event.class));
    }

    @Test
    void createDraft_ownerIdAndIdInBody_areIgnoredInFavourOfTheGatewayIdentity() throws Exception {
        stubSaveWithId(10L);
        String withForcedOwner = """
                {
                    "id": 999,
                    "ownerId": 4242,
                    "name": "Rock Fest 2026",
                    "venue": "Main Stadium",
                    "city": "Warsaw",
                    "startsAt": "2026-05-20T19:00:00",
                    "price": 149.99,
                    "capacity": 100
                }
                """;

        mockMvc.perform(organizer(withForcedOwner))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(10))
                .andExpect(jsonPath("$.ownerId").value(7));

        Event persisted = capturedSavedEvent();
        assertThat(persisted.getOwnerId()).isEqualTo(7L);
    }

    @Test
    void listEvents_withoutAnyIdentityHeader_staysOpen() throws Exception {
        mockMvc.perform(get("/api/events"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    void publish_draftWithFutureDate_returns200WithPublishedManagementDto() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, FUTURE_START));
        stubPublishWrite();

        mockMvc.perform(publishAsOrganizer())
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(EVENT_ID))
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.ownerId").value(7))
                .andExpect(jsonPath("$.name").value("Rock Fest 2026"))
                .andExpect(jsonPath("$.startsAt").value("2026-05-20T19:00:00"))
                .andExpect(jsonPath("$.capacity").value(100))
                .andExpect(jsonPath("$.availableTickets").value(100))
                .andExpect(jsonPath("$.soldTickets").value(0))
                .andExpect(jsonPath("$.cancellationPending").value(false));

        assertThat(capturedPublishedEvent().getStatus()).isEqualTo(EventStatus.PUBLISHED);
    }

    @Test
    void publish_draftStartingInThePast_returns400NamingStartsAtAndSavesNothing() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, PAST_START));

        mockMvc.perform(publishAsOrganizer())
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.errors.startsAt").exists())
                .andExpect(jsonPath("$.detail").value(containsString("startsAt")))
                .andExpect(jsonPath("$.detail").value(containsString("event date must be in the future")));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void publish_draftStartingExactlyNow_returns400NamingStartsAt() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, FIXED_NOW));

        mockMvc.perform(publishAsOrganizer())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.startsAt").exists());

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void publish_alreadyPublishedEvent_returns409NamingBothStatusesAndSavesNothing() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.PUBLISHED, FUTURE_START));

        mockMvc.perform(publishAsOrganizer())
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Illegal Event Status Transition"))
                .andExpect(jsonPath("$.currentStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.requestedStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.detail").value(containsString("PUBLISH")))
                .andExpect(jsonPath("$.detail").value(containsString("status PUBLISHED")));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void publish_cancelledEvent_returns409NamingCurrentAndRequestedStatus() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.CANCELLED, FUTURE_START));

        mockMvc.perform(publishAsOrganizer())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.currentStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.requestedStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.detail").value(containsString("status CANCELLED")))
                .andExpect(jsonPath("$.detail").value(containsString("to PUBLISHED")));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void publish_finishedEvent_returns409NamingCurrentAndRequestedStatus() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.FINISHED, FUTURE_START));

        mockMvc.perform(publishAsOrganizer())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.currentStatus").value("FINISHED"))
                .andExpect(jsonPath("$.requestedStatus").value("PUBLISHED"));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void publish_foreignEvent_returns404AndSavesNothing() throws Exception {
        // A foreign owner, a seeded row without an owner and an unknown id all make the owner-scoped
        // lookup empty, so the caller cannot tell them apart (issue #158, req 4.3).
        when(eventRepository.findOwnedById(EVENT_ID, 7L)).thenReturn(Optional.empty());

        mockMvc.perform(publishAsOrganizer())
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andExpect(jsonPath("$.detail").value("Event not found for id: " + EVENT_ID));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void publish_lostOptimisticLockingRace_returns409() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, FUTURE_START));
        when(eventRepository.saveAndFlush(any(Event.class))).thenThrow(
                new ObjectOptimisticLockingFailureException(Event.class, EVENT_ID));

        mockMvc.perform(publishAsOrganizer())
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Conflict"))
                .andExpect(jsonPath("$.detail").value(containsString("concurrent request")));
    }

    @Test
    void publish_customerRole_returns403AndTouchesNoEvent() throws Exception {
        mockMvc.perform(post("/api/events/" + EVENT_ID + "/publish")
                        .header(USER_ID_HEADER, "7")
                        .header(USER_ROLE_HEADER, CUSTOMER))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.requiredRole").value(ORGANIZER));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void publish_missingIdentityHeader_returns401AndTouchesNoEvent() throws Exception {
        mockMvc.perform(post("/api/events/" + EVENT_ID + "/publish"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Unauthorized"));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void cancel_publishedEventWithCompleteSweep_returns200WithCancelledStatusAndReason() throws Exception {
        Event event = ownedEvent(EventStatus.PUBLISHED, FUTURE_START);
        stubOwnedEvent(event);
        stubCancellationWrites(event);
        when(bookingClient.cancelEvent(EVENT_ID))
                .thenReturn(new EventCancellationSummary(EVENT_ID, 1, 2, 0, 0, true));

        mockMvc.perform(cancelAsOrganizer("\"The venue withdrew\""))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value("The venue withdrew"))
                .andExpect(jsonPath("$.refundsPending").value(false));

        Event cancelled = capturedCancellationWrite();
        assertThat(cancelled.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(cancelled.getCancelReason()).isEqualTo("The venue withdrew");
        assertThat(cancelled.isCancellationPending()).as("complete sweep settles the cancellation").isFalse();
    }

    /**
     * Req 5.5: an incomplete sweep is not an error - the event is cancelled and the organizer is told
     * through 202 that the refunds are still in progress, with the cancellation left pending.
     */
    @Test
    void cancel_incompleteSweep_returns202WithRefundsPendingAndKeepsTheCancellationPending() throws Exception {
        Event event = ownedEvent(EventStatus.PUBLISHED, FUTURE_START);
        stubOwnedEvent(event);
        stubCancellationWrites(event);
        when(bookingClient.cancelEvent(EVENT_ID))
                .thenReturn(new EventCancellationSummary(EVENT_ID, 0, 1, 0, 0, false));

        mockMvc.perform(cancelAsOrganizer("\"Artists cancelled\""))
                .andExpect(status().isAccepted())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value("Artists cancelled"))
                .andExpect(jsonPath("$.refundsPending").value(true));

        assertThat(capturedCancellationWrite().isCancellationPending()).isTrue();
    }

    @Test
    void cancel_draftEvent_returns409NamingTheRejectedTransitionAndWritesNothing() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, FUTURE_START));

        mockMvc.perform(cancelAsOrganizer("\"Not ready yet\""))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Illegal Event Status Transition"))
                .andExpect(jsonPath("$.currentStatus").value("DRAFT"))
                .andExpect(jsonPath("$.requestedStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.detail").value(containsString("only PUBLISHED events can be cancelled")));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    /**
     * Req 5.1: an event that already took place cannot be called off. It is stored as PUBLISHED here and
     * only reports FINISHED, which is the status the cancel guard judges on.
     */
    @Test
    void cancel_publishedEventThatAlreadyStarted_returns409AsFinished() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.PUBLISHED, PAST_START));

        mockMvc.perform(cancelAsOrganizer("\"Too late to cancel\""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.currentStatus").value("FINISHED"))
                .andExpect(jsonPath("$.requestedStatus").value("CANCELLED"));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void cancel_storedFinishedEvent_returns409NamingBothStatuses() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.FINISHED, PAST_START));

        mockMvc.perform(cancelAsOrganizer("\"Already over\""))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.currentStatus").value("FINISHED"))
                .andExpect(jsonPath("$.requestedStatus").value("CANCELLED"));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void cancel_foreignEvent_returns404AndSweepsNothing() throws Exception {
        when(eventRepository.findOwnedById(EVENT_ID, 7L)).thenReturn(Optional.empty());

        mockMvc.perform(cancelAsOrganizer("\"Someone else's event\""))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Event Not Found"));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void cancel_blankReason_returns400NamingReasonAndWritesNothing() throws Exception {
        mockMvc.perform(cancelAsOrganizer("\"   \""))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.errors.reason").exists())
                .andExpect(jsonPath("$.detail").value(containsString("reason")));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void cancel_missingReason_returns400NamingReason() throws Exception {
        mockMvc.perform(post("/api/events/" + EVENT_ID + "/cancel")
                        .header(USER_ID_HEADER, "7")
                        .header(USER_ROLE_HEADER, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.reason").exists());
    }

    @Test
    void cancel_reasonLongerThan500_returns400NamingReason() throws Exception {
        mockMvc.perform(cancelAsOrganizer("\"" + "R".repeat(501) + "\""))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.errors.reason").exists())
                .andExpect(jsonPath("$.detail").value(containsString("reason")));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
    }

    @Test
    void updateDraft_validEditOfEmptyDraft_returns200WithNewValuesAndFullFreePool() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, FUTURE_START));
        String edited = body("\"Updated Rock Fest\"", "\"A fresh draft description\"", "\"Aux Arena\"", "\"Krakow\"",
                "\"2026-06-01T20:00:00\"", "99.50", "200");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(EVENT_ID))
                .andExpect(jsonPath("$.name").value("Updated Rock Fest"))
                .andExpect(jsonPath("$.description").value("A fresh draft description"))
                .andExpect(jsonPath("$.venue").value("Aux Arena"))
                .andExpect(jsonPath("$.city").value("Krakow"))
                .andExpect(jsonPath("$.startsAt").value("2026-06-01T20:00:00"))
                .andExpect(jsonPath("$.price").value(99.50))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.ownerId").value(7))
                .andExpect(jsonPath("$.capacity").value(200))
                .andExpect(jsonPath("$.availableTickets").value(200))
                .andExpect(jsonPath("$.soldTickets").value(0));

        verify(eventRepository, never()).delete(any(Event.class));
    }

    @Test
    void updateDraft_blankName_returns400NamingNameAndKeepsDraft() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, FUTURE_START));
        String edited = body("\"\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-06-01T20:00:00\"", "149.99", "100");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.errors.name").exists())
                .andExpect(jsonPath("$.detail").value(containsString("name")));
    }

    @Test
    void updateDraft_capacityBelowOne_returns400NamingCapacity() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, FUTURE_START));
        String edited = body("\"Updated Rock Fest\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-06-01T20:00:00\"", "149.99", "0");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.errors.capacity").exists())
                .andExpect(jsonPath("$.detail").value(containsString("capacity")));
    }

    @Test
    void updateDraft_pastStart_returns400NamingStartsAt() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, FUTURE_START));
        String edited = body("\"Updated Rock Fest\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2020-05-20T19:00:00\"", "149.99", "100");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.errors.startsAt").exists())
                .andExpect(jsonPath("$.detail").value(containsString("startsAt")));
    }

    @Test
    void updateDraft_capacityBelowAlreadySold_returns400NamingCapacity() throws Exception {
        stubOwnedEvent(ownedDraftWithSoldTickets(5));
        String edited = body("\"Updated Rock Fest\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-06-01T20:00:00\"", "149.99", "3");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.errors.capacity").exists())
                .andExpect(jsonPath("$.detail").value(containsString("5 tickets already sold")));
    }

    @Test
    void updateDraft_foreignOrSeededOrUnknownEvent_returns404() throws Exception {
        when(eventRepository.findOwnedById(EVENT_ID, 7L)).thenReturn(Optional.empty());

        mockMvc.perform(updateAsOrganizer(VALID_BODY))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Event Not Found"));
    }

    @Test
    void updateDraft_customerRole_returns403() throws Exception {
        mockMvc.perform(jsonViaPut(body("\"X\"", "null", "\"v\"", "\"c\"",
                        "\"2026-06-01T20:00:00\"", "10.00", "50"))
                        .header(USER_ID_HEADER, "7").header(USER_ROLE_HEADER, CUSTOMER))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.requiredRole").value(ORGANIZER));
    }

    @Test
    void updateEvent_publishedEditsNameVenueCityAndPastDate_returns200() throws Exception {
        stubOwnedEvent(ownedPublishedEvent(0));
        String edited = body("\"Updated Rock Fest\"", "null", "\"Aux Arena\"", "\"Krakow\"",
                "\"2020-05-20T19:00:00\"", "149.99", "120");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.name").value("Updated Rock Fest"))
                .andExpect(jsonPath("$.venue").value("Aux Arena"))
                .andExpect(jsonPath("$.city").value("Krakow"))
                .andExpect(jsonPath("$.startsAt").value("2020-05-20T19:00:00"))
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.capacity").value(120))
                .andExpect(jsonPath("$.availableTickets").value(120));
    }

    @Test
    void updateEvent_publishedCapacityBelowSold_returns400NamingBothNumbers() throws Exception {
        stubOwnedEvent(ownedPublishedEvent(40));
        String edited = body("\"Updated Rock Fest\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-06-01T20:00:00\"", "149.99", "30");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.errors.capacity").exists())
                .andExpect(jsonPath("$.detail").value(containsString("30")))
                .andExpect(jsonPath("$.detail").value(containsString("40 tickets already sold")));
    }

    @Test
    void updateEvent_publishedCapacityEqualToSold_returns200WithNoFreeTickets() throws Exception {
        stubOwnedEvent(ownedPublishedEvent(40));
        String edited = body("\"Updated Rock Fest\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-06-01T20:00:00\"", "149.99", "40");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capacity").value(40))
                .andExpect(jsonPath("$.availableTickets").value(0))
                .andExpect(jsonPath("$.soldTickets").value(40));
    }

    @Test
    void updateEvent_publishedPriceChangeWithSold_returns409FrozenPrice() throws Exception {
        stubOwnedEvent(ownedPublishedEvent(5));
        String edited = body("\"Updated Rock Fest\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-06-01T20:00:00\"", "99.50", "100");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Event Price Frozen"))
                .andExpect(jsonPath("$.detail").value(containsString("price is frozen once tickets are reserved")));
    }

    @Test
    void updateEvent_publishedUnchangedPriceWithSold_returns200() throws Exception {
        stubOwnedEvent(ownedPublishedEvent(5));
        String edited = body("\"Updated Rock Fest\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-06-01T20:00:00\"", "149.99", "150");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(149.99))
                .andExpect(jsonPath("$.capacity").value(150))
                .andExpect(jsonPath("$.availableTickets").value(145));
    }

    @Test
    void updateEvent_publishedPriceChangeWithNoSold_returns200() throws Exception {
        stubOwnedEvent(ownedPublishedEvent(0));
        String edited = body("\"Updated Rock Fest\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2026-06-01T20:00:00\"", "99.50", "100");

        mockMvc.perform(updateAsOrganizer(edited))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(99.50));
    }

    @Test
    void updateEvent_publishedForeignEvent_returns404() throws Exception {
        when(eventRepository.findOwnedById(EVENT_ID, 7L)).thenReturn(Optional.empty());

        mockMvc.perform(updateAsOrganizer(body("\"Updated Rock Fest\"", "null", "\"Main Stadium\"", "\"Warsaw\"",
                "\"2020-05-20T19:00:00\"", "99.50", "100")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Event Not Found"));
    }

    @Test
    void deleteDraft_emptyDraft_returns204AndDeletesTheRow() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, FUTURE_START));
        when(seatHoldRepository.existsByEventId(EVENT_ID)).thenReturn(false);

        mockMvc.perform(deleteAsOrganizer())
                .andExpect(status().isNoContent());

        verify(eventRepository).delete(any(Event.class));
    }

    @Test
    void deleteDraft_draftWithSoldTickets_returns409TellingToCancelAndKeepsTheRow() throws Exception {
        stubOwnedEvent(ownedDraftWithSoldTickets(4));

        mockMvc.perform(deleteAsOrganizer())
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Event Has Tickets"))
                .andExpect(jsonPath("$.detail").value(containsString("4 tickets taken")))
                .andExpect(jsonPath("$.detail").value(containsString("cancel")));

        verify(eventRepository, never()).delete(any(Event.class));
    }

    @Test
    void deleteDraft_draftWithOpenSeatHold_returns409AndKeepsTheRow() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.DRAFT, FUTURE_START));
        when(seatHoldRepository.existsByEventId(EVENT_ID)).thenReturn(true);

        mockMvc.perform(deleteAsOrganizer())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Event Has Tickets"))
                .andExpect(jsonPath("$.detail").value(containsString("open seat hold")))
                .andExpect(jsonPath("$.detail").value(containsString("cancel")));

        verify(eventRepository, never()).delete(any(Event.class));
    }

    @Test
    void deleteDraft_publishedEvent_returns409CancelInstead() throws Exception {
        stubOwnedEvent(ownedEvent(EventStatus.PUBLISHED, FUTURE_START));

        mockMvc.perform(deleteAsOrganizer())
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Illegal Event Status Transition"))
                .andExpect(jsonPath("$.currentStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.detail").value(containsString("DRAFT")));

        verify(eventRepository, never()).delete(any(Event.class));
    }

    @Test
    void deleteDraft_foreignOrSeededOrUnknownEvent_returns404() throws Exception {
        when(eventRepository.findOwnedById(EVENT_ID, 7L)).thenReturn(Optional.empty());

        mockMvc.perform(deleteAsOrganizer())
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Event Not Found"));

        verify(eventRepository, never()).delete(any(Event.class));
    }

    @Test
    void deleteDraft_customerRole_returns403AndDeletesNothing() throws Exception {
        mockMvc.perform(delete("/api/events/" + EVENT_ID + "/management")
                        .header(USER_ID_HEADER, "7")
                        .header(USER_ROLE_HEADER, CUSTOMER))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.requiredRole").value(ORGANIZER));

        verify(eventRepository, never()).delete(any(Event.class));
    }

    private void assertFieldRejected(String requestBody, String field) throws Exception {
        stubSaveWithId(10L);

        mockMvc.perform(organizer(requestBody))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.errors." + field).exists())
                .andExpect(jsonPath("$.detail").value(containsString(field)));

        verify(eventRepository, never()).save(any(Event.class));
    }

    /**
     * Makes the mocked repositories behave like JPA for a create: the event and its default sector
     * come back with an id, and saving the seats hands back what it was given (issue #175 - creating
     * an event now writes its default seating plan in the same transaction).
     */
    private void stubSaveWithId(long id) {
        when(eventRepository.save(any(Event.class))).thenAnswer(invocation -> {
            Event toSave = invocation.getArgument(0);
            toSave.setId(id);
            return toSave;
        });
        when(sectorRepository.save(any(Sector.class))).thenAnswer(invocation -> {
            Sector toSave = invocation.getArgument(0);
            toSave.setId(900L);
            return toSave;
        });
        when(seatRepository.saveAll(ArgumentMatchers.<Iterable<Seat>>any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    /** Makes {@code EVENT_ID} the caller's own event with the given status and start. */
    private void stubOwnedEvent(Event event) {
        when(eventRepository.findOwnedById(EVENT_ID, 7L)).thenReturn(Optional.of(event));
    }

    /** Lets the write of the publish return the very instance it was handed. */
    private void stubPublishWrite() {
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private Event capturedPublishedEvent() {
        ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
        verify(eventRepository).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    /** Lets both writes of a cancellation return the instance it was handed, and lets phase two read it back. */
    private void stubCancellationWrites(Event event) {
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(eventRepository.findById(EVENT_ID)).thenReturn(Optional.of(event));
    }

    /**
     * The event as the cancellation left it. A cancellation writes twice - mark and settle - so the
     * capture accepts more than one call, and in this slice both writes carry the same instance.
     */
    private Event capturedCancellationWrite() {
        ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
        verify(eventRepository, atLeastOnce()).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    private MockHttpServletRequestBuilder cancelAsOrganizer(String reasonJson) {
        return post("/api/events/" + EVENT_ID + "/cancel")
                .header(USER_ID_HEADER, "7")
                .header(USER_ROLE_HEADER, ORGANIZER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": " + reasonJson + "}");
    }

    private Event ownedEvent(EventStatus status, LocalDateTime startsAt) {
        Event event = new Event();
        event.setId(EVENT_ID);
        event.setName("Rock Fest 2026");
        event.setVenue("Main Stadium");
        event.setCity("Warsaw");
        event.setPrice(new BigDecimal("149.99"));
        event.setStartsAt(startsAt);
        event.setStatus(status);
        event.setOwnerId(7L);
        event.setAvailableTickets(100);
        event.setSoldTickets(0);
        event.setCancellationPending(false);
        return event;
    }

    /** A DRAFT owned by the caller that already sold {@code soldTickets} of its 100 seat capacity. */
    private Event ownedDraftWithSoldTickets(int soldTickets) {
        Event event = ownedEvent(EventStatus.DRAFT, FUTURE_START);
        event.setSoldTickets(soldTickets);
        event.setAvailableTickets(100 - soldTickets);
        return event;
    }

    /** A PUBLISHED owned by the caller that already sold {@code soldTickets} of its 100 seat capacity. */
    private Event ownedPublishedEvent(int soldTickets) {
        Event event = ownedEvent(EventStatus.PUBLISHED, FUTURE_START);
        event.setSoldTickets(soldTickets);
        event.setAvailableTickets(100 - soldTickets);
        return event;
    }

    private MockHttpServletRequestBuilder updateAsOrganizer(String body) {
        return jsonViaPut(body).header(USER_ID_HEADER, "7").header(USER_ROLE_HEADER, ORGANIZER);
    }

    private MockHttpServletRequestBuilder jsonViaPut(String body) {
        return put("/api/events/" + EVENT_ID + "/management")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder deleteAsOrganizer() {
        return delete("/api/events/" + EVENT_ID + "/management")
                .header(USER_ID_HEADER, "7")
                .header(USER_ROLE_HEADER, ORGANIZER);
    }

    private MockHttpServletRequestBuilder publishAsOrganizer() {
        return post("/api/events/" + EVENT_ID + "/publish")
                .header(USER_ID_HEADER, "7")
                .header(USER_ROLE_HEADER, ORGANIZER);
    }

    private Event capturedSavedEvent() {
        ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
        verify(eventRepository).save(captor.capture());
        return captor.getValue();
    }

    private MockHttpServletRequestBuilder organizer(String body) {
        return json(body).header(USER_ID_HEADER, "7").header(USER_ROLE_HEADER, ORGANIZER);
    }

    private MockHttpServletRequestBuilder json(String body) {
        return post("/api/events").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /**
     * A request body with one field replaced at a time, so every test isolates a single violation.
     */
    private static String body(String name, String description, String venue, String city,
                               String startsAt, String price, String capacity) {
        return """
                {
                    "name": %s,
                    "description": %s,
                    "venue": %s,
                    "city": %s,
                    "startsAt": %s,
                    "price": %s,
                    "capacity": %s
                }
                """.formatted(name, description, venue, city, startsAt, price, capacity);
    }
}
