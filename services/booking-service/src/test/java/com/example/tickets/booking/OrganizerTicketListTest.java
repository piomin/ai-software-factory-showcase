package com.example.tickets.booking;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Organizer ticket roster and counters (#251, req 5.6, N4, N5) through
 * {@code GET /api/events/{eventId}/tickets} with a mocked event-service: VOID tickets are excluded
 * from every counter and {@code remaining} is the VALID count only; the rows carry guest name, seat,
 * status and check-in time but never a ticket code - no seeded code may appear anywhere in the raw
 * answer body; unknown/foreign events collapse into the event 404 without leaking that tickets
 * exist, non-organizers never reach the event-service call. Runs on its own in-memory database so
 * no ticket row can collide with another test class.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OrganizerTicketListTest {

    /** Own database per run: no id or ticket row can collide with another test class or agent. */
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:organizer-list-"
                + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
    }

    private static final LocalDateTime ISSUED_AT = LocalDateTime.of(2026, 6, 1, 10, 0);
    private static final LocalDateTime CHECKED_IN_AT = LocalDateTime.of(2026, 6, 1, 18, 30);

    private static final long EVENT_ID = 710L;
    private static final long OTHER_EVENT_ID = 910L;
    private static final long OWNER = 820L;

    private static final String USER_ID = "X-User-Id";
    private static final String USER_ROLE = "X-User-Role";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private TicketRepository ticketRepository;

    @MockitoBean
    private EventServiceClient eventServiceClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        // Counters aggregate the whole event, so every test starts from an empty ticket table.
        ticketRepository.deleteAll();
        when(eventServiceClient.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER"))
                .thenReturn(new OrganizerEventDetails(EVENT_ID, "PUBLISHED",
                        LocalDateTime.of(2026, 6, 1, 19, 30)));
    }

    /** Saves a ticket of the event and returns its (test-unique) code. */
    private String saveTicket(long eventId, TicketStatus status, String seatLabel, String guestName) {
        String code = "ol-" + UUID.randomUUID();
        ticketRepository.save(new Ticket(null, code, 1L, eventId, seatLabel, status, ISSUED_AT,
                status == TicketStatus.USED ? CHECKED_IN_AT : null,
                status == TicketStatus.USED ? OWNER : null, guestName));
        return code;
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder list(long eventId) {
        return get("/api/events/" + eventId + "/tickets")
                .header(USER_ID, OWNER)
                .header(USER_ROLE, "ORGANIZER");
    }

    /**
     * Req 5.6: two VALID, one USED and two VOID tickets of the event answer issued = 3 (VOID out),
     * checkedIn = 1, remaining = 2 (VALID only); tickets of another event never count. The row list
     * still shows the VOID rows so the roster stays complete.
     */
    @Test
    void counters_excludeVoidTicketsAndRemainingCountsValidOnly() throws Exception {
        saveTicket(EVENT_ID, TicketStatus.VALID, "Parterre A 1", "Guest One");
        saveTicket(EVENT_ID, TicketStatus.VALID, "Parterre A 2", "Guest Two");
        saveTicket(EVENT_ID, TicketStatus.USED, "Parterre A 3", "Guest Three");
        saveTicket(EVENT_ID, TicketStatus.VOID, "Parterre A 4", "Guest Gone");
        saveTicket(EVENT_ID, TicketStatus.VOID, null, "Guest Also Gone");
        saveTicket(OTHER_EVENT_ID, TicketStatus.VALID, "Balcony B 1", "Foreign Guest");

        mockMvc.perform(list(EVENT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issued").value(3))
                .andExpect(jsonPath("$.checkedIn").value(1))
                .andExpect(jsonPath("$.remaining").value(2))
                .andExpect(jsonPath("$.tickets.length()").value(5));
    }

    /**
     * N5 (test on the response body): rows expose guest name, seat, status and check-in time - and
     * none of the five seeded codes, nor a "code" field of its own, appears anywhere in the body.
     */
    @Test
    void rows_exposeGuestSeatStatusAndCheckedInAtAndContainNoTicketCodeAnywhere() throws Exception {
        List<String> codes = new ArrayList<>();
        codes.add(saveTicket(EVENT_ID, TicketStatus.USED, "Parterre A 1", "Guest One"));
        codes.add(saveTicket(EVENT_ID, TicketStatus.VALID, null, "Guest Two"));
        codes.add(saveTicket(EVENT_ID, TicketStatus.VOID, "Parterre A 3", "Guest Gone"));

        String body = mockMvc.perform(list(EVENT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tickets[0].guestName").value("Guest One"))
                .andExpect(jsonPath("$.tickets[0].seat").value("Parterre A 1"))
                .andExpect(jsonPath("$.tickets[0].status").value("USED"))
                .andExpect(jsonPath("$.tickets[0].checkedInAt").value("2026-06-01T18:30:00"))
                .andExpect(jsonPath("$.tickets[1].seat").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.tickets[1].checkedInAt").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.tickets[2].status").value("VOID"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("code");
        assertThat(codes).allSatisfy(code -> assertThat(body).doesNotContain(code));
    }

    /** An event without tickets answers zero counters and an empty list, not an error. */
    @Test
    void eventWithoutTickets_answersZeroCountersAndEmptyList() throws Exception {
        mockMvc.perform(list(EVENT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issued").value(0))
                .andExpect(jsonPath("$.checkedIn").value(0))
                .andExpect(jsonPath("$.remaining").value(0))
                .andExpect(jsonPath("$.tickets.length()").value(0));
    }

    /** Req 2.2 pattern of #248: a CUSTOMER is refused before the event-service call, nothing leaks. */
    @Test
    void nonOrganizerRole_answers403WithoutAnyTicketInfo() throws Exception {
        String code = saveTicket(EVENT_ID, TicketStatus.VALID, "Parterre A 1", "Guest One");

        String body = mockMvc.perform(get("/api/events/" + EVENT_ID + "/tickets")
                        .header(USER_ID, OWNER)
                        .header(USER_ROLE, "CUSTOMER"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.requiredRole").value("ORGANIZER"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain(code, "Guest One", "Parterre A 1");
        verifyNoInteractions(eventServiceClient);
    }

    @Test
    void withoutIdentityHeader_answers401() throws Exception {
        mockMvc.perform(get("/api/events/" + EVENT_ID + "/tickets"))
                .andExpect(status().isUnauthorized());
    }

    /**
     * N4/N3: ownership is decided by event-service; its single 404 for "unknown or not yours"
     * passes through as the event 404 - the body proves no roster was assembled.
     */
    @Test
    void foreignOrUnknownEvent_answersEvent404WithoutTicketInfo() throws Exception {
        String code = saveTicket(EVENT_ID, TicketStatus.VALID, "Parterre A 1", "Guest One");
        when(eventServiceClient.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER"))
                .thenThrow(new EventNotFoundException(EVENT_ID));

        String body = mockMvc.perform(list(EVENT_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain(code, "Guest One", "Parterre A 1");
    }

    /** Defensive branch: a null management answer (no stub) is the same event 404. */
    @Test
    void nullManagementEvent_answersEvent404() throws Exception {
        saveTicket(EVENT_ID, TicketStatus.VALID, "Parterre A 1", "Guest One");
        when(eventServiceClient.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER")).thenReturn(null);

        mockMvc.perform(list(EVENT_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Event Not Found"));
    }

    /** N6: an unreachable event-service is 503; the roster is never assembled from a stale guess. */
    @Test
    void eventServiceDown_answers503() throws Exception {
        saveTicket(EVENT_ID, TicketStatus.VALID, "Parterre A 1", "Guest One");
        when(eventServiceClient.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER"))
                .thenThrow(new ServiceUnavailableException("Event service is unavailable"));

        mockMvc.perform(list(EVENT_ID))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Service Unavailable"));
    }
}
