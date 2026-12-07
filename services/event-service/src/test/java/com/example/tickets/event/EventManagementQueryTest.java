package com.example.tickets.event;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Organizer reads of their own events - {@code GET /api/events/mine} and
 * {@code GET /api/events/{id}/management} (issue #158, req 4.1-4.3). Identity is resolved from the
 * gateway headers exactly as for creation, so 401/403 need no repository call; a foreign owner, a
 * seeded row without an owner and an unknown id all collapse into the one 404 body. The real
 * {@link EventService} is imported, only the repositories are mocked.
 */
@WebMvcTest(EventManagementController.class)
@Import({IdentityConfiguration.class, EventService.class, EventStatusGuard.class, EventCancellationService.class})
class EventManagementQueryTest {

    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";
    private static final String CUSTOMER = "CUSTOMER";
    private static final long OWNER = 7L;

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

    /** Only needed so the cancel endpoint of the controller has its collaborator; never called here. */
    @MockitoBean
    private EventCancellationClient bookingClient;

    @TestConfiguration
    static class FixedClockConfiguration {

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), TimeConfiguration.EVENT_ZONE);
        }
    }

    @Test
    void listMine_returnsOwnedEventsNewestFirstWithCountersAndDraft() throws Exception {
        Event newer = owned(20L, "Autumn Arena", EventStatus.DRAFT,
                LocalDateTime.of(2026, 11, 20, 19, 0), 40, 0, null, false);
        Event older = owned(11L, "Spring Stadium", EventStatus.PUBLISHED,
                LocalDateTime.of(2026, 5, 10, 20, 0), 80, 20, "Vendor withdrew", true);
        // The repository orders newest first; the query test feeds that order through.
        when(eventRepository.findOwnedEvents(OWNER)).thenReturn(List.of(newer, older));

        mockMvc.perform(get("/api/events/mine")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(20))
                .andExpect(jsonPath("$[0].status").value("DRAFT"))
                .andExpect(jsonPath("$[0].startsAt").value("2026-11-20T19:00:00"))
                .andExpect(jsonPath("$[0].availableTickets").value(40))
                .andExpect(jsonPath("$[0].soldTickets").value(0))
                .andExpect(jsonPath("$[0].capacity").value(40))
                .andExpect(jsonPath("$[1].id").value(11))
                .andExpect(jsonPath("$[1].status").value("PUBLISHED"))
                .andExpect(jsonPath("$[1].availableTickets").value(80))
                .andExpect(jsonPath("$[1].soldTickets").value(20))
                .andExpect(jsonPath("$[1].capacity").value(100))
                .andExpect(jsonPath("$[1].venue").value("Old Town Hall"))
                .andExpect(jsonPath("$[1].city").value("Krakow"))
                .andExpect(jsonPath("$[1].price").value(30.00))
                .andExpect(jsonPath("$[1].cancelReason").value("Vendor withdrew"))
                .andExpect(jsonPath("$[1].cancellationPending").value(true));

        verify(eventRepository).findOwnedEvents(OWNER);
    }

    @Test
    void management_returnsFullDetailsIncludingDescriptionAndCancelReason() throws Exception {
        Event owned = owned(11L, "Spring Stadium", EventStatus.CANCELLED,
                LocalDateTime.of(2026, 5, 10, 20, 0), 80, 20, "Venue unavailable", true);
        owned.setDescription("An evening of chamber music.");
        when(eventRepository.findOwnedById(11L, OWNER)).thenReturn(Optional.of(owned));

        mockMvc.perform(get("/api/events/11/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(11))
                .andExpect(jsonPath("$.name").value("Spring Stadium"))
                .andExpect(jsonPath("$.description").value("An evening of chamber music."))
                .andExpect(jsonPath("$.cancelReason").value("Venue unavailable"))
                .andExpect(jsonPath("$.capacity").value(100))
                .andExpect(jsonPath("$.availableTickets").value(80))
                .andExpect(jsonPath("$.soldTickets").value(20))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.ownerId").value(OWNER))
                .andExpect(jsonPath("$.cancellationPending").value(true));
    }

    @Test
    void management_anotherOrganizersEvent_returns404() throws Exception {
        when(eventRepository.findOwnedById(500L, OWNER)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/events/500/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andExpect(jsonPath("$.detail").value("Event not found for id: 500"));
    }

    @Test
    void management_seededEventWithoutOwner_returns404() throws Exception {
        // A seeded row has owner_id NULL, so the owner-scoped query returns empty for every caller.
        when(eventRepository.findOwnedById(3L, OWNER)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/events/3/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Event not found for id: 3"));
    }

    @Test
    void management_unknownEvent_returns404ByteIdenticalToForeignOwnerCase() throws Exception {
        String foreignBody = mockMvc.perform(get("/api/events/900/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        when(eventRepository.findOwnedById(900L, OWNER)).thenReturn(Optional.empty());

        MvcResult unknown = mockMvc.perform(get("/api/events/900/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isNotFound())
                .andReturn();
        String unknownBody = unknown.getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(unknownBody).isEqualTo(foreignBody);
    }

    @Test
    void listMine_customerRole_returns403() throws Exception {
        mockMvc.perform(get("/api/events/mine")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, CUSTOMER))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.requiredRole").value(ORGANIZER));
    }

    @Test
    void management_customerRole_returns403() throws Exception {
        mockMvc.perform(get("/api/events/11/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, CUSTOMER))
                .andExpect(status().isForbidden());
    }

    @Test
    void listMine_missingIdentityHeader_returns401() throws Exception {
        mockMvc.perform(get("/api/events/mine"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Unauthorized"));
    }

    @Test
    void management_missingIdentityHeader_returns401() throws Exception {
        mockMvc.perform(get("/api/events/11/management"))
                .andExpect(status().isUnauthorized());
    }

    private static Event owned(long id, String name, EventStatus status, LocalDateTime startsAt,
                               int available, int sold, String cancelReason, boolean cancellationPending) {
        Event event = new Event();
        event.setId(id);
        event.setName(name);
        event.setVenue("Old Town Hall");
        event.setCity("Krakow");
        event.setPrice(new BigDecimal("30.00"));
        event.setStatus(status);
        event.setStartsAt(startsAt);
        event.setOwnerId(OWNER);
        event.setAvailableTickets(available);
        event.setSoldTickets(sold);
        event.setCancelReason(cancelReason);
        event.setCancellationPending(cancellationPending);
        return event;
    }
}
