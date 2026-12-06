package com.example.tickets.event;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Organizer event creation through {@code POST /api/events} (issue #149, req 1.3/1.4, 2.1-2.4, 3.2):
 * identity comes from the gateway headers only, the role guard answers 401/403 as Problem Details,
 * and every constraint violation names its field. The real {@link EventService} is imported so the
 * future-start check runs against a fixed clock; only the repositories are mocked.
 */
@WebMvcTest({EventManagementController.class, EventController.class})
@Import({IdentityConfiguration.class, EventService.class})
class EventManagementControllerTest {

    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";
    private static final String CUSTOMER = "CUSTOMER";
    private static final Instant FIXED_INSTANT = Instant.parse("2026-01-01T10:00:00Z");
    private static final ZoneId FIXED_ZONE = TimeConfiguration.EVENT_ZONE;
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
    private EventAvailabilityService availabilityService;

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

        verify(eventRepository, never()).save(any(Event.class));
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

    private void stubSaveWithId(long id) {
        when(eventRepository.save(any(Event.class))).thenAnswer(invocation -> {
            Event toSave = invocation.getArgument(0);
            toSave.setId(id);
            return toSave;
        });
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
