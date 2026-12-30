package com.example.tickets.booking;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Organizer check-in (#248, req 5.1-5.5, N1's HTTP surface, N3, N5, N6, assumption 4) through
 * {@code POST /api/events/{eventId}/check-in} with a mocked event-service and a fixed UTC clock:
 * identity and role from the gateway headers, event verified before any ticket is read, the
 * collapse of unknown/foreign-event codes into one 404 body, the Europe/Warsaw window against the
 * UTC clock, the USED/VOID answers and the 503 of an unreachable event-service - and the code
 * never appearing in a log line or an error body. Runs on its own in-memory database so no id or
 * ticket row can collide with another test class.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TicketCheckInTest {

    /** Own database per run: no id or ticket row can collide with another test class or agent. */
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:checkin-"
                + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
    }

    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-01T16:00:00Z");
    private static final LocalDateTime NOW = LocalDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);

    /** Warsaw-local event start (assumption 4): 19:30 CEST -> the UTC window is 13:30Z..05:30Z(+1d). */
    private static final LocalDateTime STARTS_AT = LocalDateTime.of(2026, 6, 1, 19, 30);

    private static final long EVENT_ID = 700L;
    private static final long OTHER_EVENT_ID = 900L;
    private static final long OWNER = 810L;

    private static final String USER_ID = "X-User-Id";
    private static final String USER_ROLE = "X-User-Role";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private TicketRepository ticketRepository;

    @MockitoBean
    private java.time.Clock clock;

    @MockitoBean
    private EventServiceClient eventServiceClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        when(clock.instant()).thenReturn(FIXED_INSTANT);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        stubPublishedEvent(STARTS_AT);
    }

    private void stubPublishedEvent(LocalDateTime startsAt) {
        stubEvent("PUBLISHED", startsAt);
    }

    private void stubEvent(String status, LocalDateTime startsAt) {
        when(eventServiceClient.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER"))
                .thenReturn(new OrganizerEventDetails(EVENT_ID, status, startsAt));
    }

    private long saveBooking(long eventId) {
        Booking booking = new Booking(null, eventId, "Customer " + OWNER, 1, Booking.Status.CONFIRMED,
                new BigDecimal("120.00"), NOW, NOW.plusMinutes(15));
        booking.setCustomerId(OWNER);
        return bookingRepository.save(booking).getId();
    }

    /** A fresh VALID ticket on the given booking/event; unique code so tests never share tickets. */
    private String issueTicket(long bookingId, long eventId, String seatLabel, String guestName) {
        String code = "ci-" + UUID.randomUUID();
        ticketRepository.save(new Ticket(null, code, bookingId, eventId, seatLabel,
                TicketStatus.VALID, NOW, null, null, guestName));
        return code;
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder checkIn(long eventId, String code) {
        return post("/api/events/" + eventId + "/check-in")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}")
                .header(USER_ID, OWNER)
                .header(USER_ROLE, "ORGANIZER");
    }

    private Ticket reload(String code) {
        return ticketRepository.findByCode(code).orElseThrow();
    }

    @Test
    void validCheckIn_flipsTicketToUsedAndReturnsGuestNameAndSeat() throws Exception {
        long bookingId = saveBooking(EVENT_ID);
        String code = issueTicket(bookingId, EVENT_ID, "Parterre A 1", "Guest One");

        mockMvc.perform(checkIn(EVENT_ID, code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.guestName").value("Guest One"))
                .andExpect(jsonPath("$.seat").value("Parterre A 1"))
                .andExpect(jsonPath("$.checkedInAt").value("2026-06-01T16:00:00"));

        Ticket ticket = reload(code);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.USED);
        // The booking clock is UTC: the stored instant is the UTC now, not the Warsaw wall time.
        assertThat(ticket.getCheckedInAt()).isEqualTo(NOW);
        assertThat(ticket.getCheckedInBy()).isEqualTo(OWNER);
    }

    /** Assumption 5: a count reservation has no seat; the answer says so with a null seat. */
    @Test
    void validCheckIn_ofCountTicket_answersWithoutASeat() throws Exception {
        long bookingId = saveBooking(EVENT_ID);
        String code = issueTicket(bookingId, EVENT_ID, null, "Guest Two");

        String body = mockMvc.perform(checkIn(EVENT_ID, code))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("\"guestName\":\"Guest Two\"", "\"seat\":null");
    }

    /** Req 5.4: the second submit names the time of the FIRST check-in, not of this attempt. */
    @Test
    void secondSubmit_answers409WithTheFirstCheckInTime() throws Exception {
        long bookingId = saveBooking(EVENT_ID);
        String code = issueTicket(bookingId, EVENT_ID, "Parterre A 1", "Guest One");
        mockMvc.perform(checkIn(EVENT_ID, code)).andExpect(status().isOk());

        when(clock.instant()).thenReturn(FIXED_INSTANT.plusSeconds(3600));

        mockMvc.perform(checkIn(EVENT_ID, code))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Ticket Already Checked In"))
                .andExpect(jsonPath("$.checkedInAt").value("2026-06-01T16:00:00"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("2026-06-01T16:00")));

        Ticket ticket = reload(code);
        assertThat(ticket.getCheckedInAt()).isEqualTo(NOW);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.USED);
    }

    /** Req 5.4: a voided ticket gets its own message, different from the already-checked-in one. */
    @Test
    void checkInOfVoidTicket_answers409WithItsOwnMessage() throws Exception {
        long bookingId = saveBooking(EVENT_ID);
        String voidCode = "ci-" + UUID.randomUUID();
        ticketRepository.save(new Ticket(null, voidCode, bookingId, EVENT_ID, "Parterre A 2",
                TicketStatus.VOID, NOW, null, null, "Guest Gone"));

        mockMvc.perform(checkIn(EVENT_ID, voidCode))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Ticket Voided"))
                .andExpect(jsonPath("$.detail")
                        .value("ticket has been voided and can no longer be checked in"));

        assertThat(reload(voidCode).getStatus()).isEqualTo(TicketStatus.VOID);
    }

    /**
     * Req 5.5: an unknown code and the valid code of ANOTHER (own, published) event answer with the
     * byte-identical 404 body - and that body carries no trace of the ticket that does exist.
     */
    @Test
    void unknownCodeAndCodeOfAnotherEvent_answerWithByteIdentical404Bodies() throws Exception {
        long otherBooking = saveBooking(OTHER_EVENT_ID);
        String foreignEventCode = issueTicket(otherBooking, OTHER_EVENT_ID, "Balcony B 3", "Guest Two");

        String unknown = mockMvc.perform(checkIn(EVENT_ID, "never-issued-code"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Ticket Not Found"))
                .andExpect(jsonPath("$.detail").value("ticket not found for this event"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String otherEvent = mockMvc.perform(checkIn(EVENT_ID, foreignEventCode))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(otherEvent).isEqualTo(unknown);
        assertThat(otherEvent).doesNotContain(foreignEventCode, "Guest Two", "Balcony B 3");
    }

    /**
     * Req 5.2 / assumption 4 with a start straddling the Warsaw DST change of 2026-03-29
     * (02:00->03:00, +01:00 -> +02:00): startsAt 01:30 local is the instant 2026-03-29T00:30Z, so
     * the window of 4/12 physical hours is 2026-03-28T20:30Z .. 2026-03-29T12:30Z - the naive
     * UTC reading of the local wall time instead says 21:30Z .. 13:30Z. The accept/reject cases
     * below land on opposite sides of that gap on each bound, so only the deliberate Warsaw
     * conversion can get them all right.
     */
    @ParameterizedTest
    @CsvSource({
            "2026-03-28T20:29:59Z, notOpen",
            "2026-03-28T20:30:00Z, ok",
            "2026-03-29T12:30:00Z, ok",
            "2026-03-29T12:30:01Z, closed",
            "2026-03-29T13:00:00Z, closed"
    })
    void windowBounds_followTheWarsawConversionNotNaiveUtc(String nowAt, String expectation) throws Exception {
        stubPublishedEvent(LocalDateTime.of(2026, 3, 29, 1, 30));
        when(clock.instant()).thenReturn(Instant.parse(nowAt));
        long bookingId = saveBooking(EVENT_ID);
        String code = issueTicket(bookingId, EVENT_ID, "Parterre A 1", "Guest One");

        if ("ok".equals(expectation)) {
            mockMvc.perform(checkIn(EVENT_ID, code)).andExpect(status().isOk());
            assertThat(reload(code).getStatus()).isEqualTo(TicketStatus.USED);
        } else {
            mockMvc.perform(checkIn(EVENT_ID, code))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.title").value("Check-in Window"))
                    .andExpect(jsonPath("$.detail").value("notOpen".equals(expectation)
                            ? "the check-in window for this event is not open yet"
                            : "the check-in window for this event has closed"));
            assertThat(reload(code).getStatus()).isEqualTo(TicketStatus.VALID);
        }
    }

    /** Non-published own event: rejected, and nothing about the existing ticket leaks. */
    @Test
    void checkInOnDraftEvent_answers409WithoutTicketInfoAndChangesNothing() throws Exception {
        long bookingId = saveBooking(EVENT_ID);
        String code = issueTicket(bookingId, EVENT_ID, "Parterre A 1", "Guest One");
        stubEvent("DRAFT", STARTS_AT);

        String body = mockMvc.perform(checkIn(EVENT_ID, code))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Event Not Published"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain(code, "Guest One", "Parterre A 1");
        assertThat(reload(code).getStatus()).isEqualTo(TicketStatus.VALID);
    }

    /**
     * N3: ownership is decided by event-service; its single 404 for "unknown or not yours" passes
     * through as booking-service's own event 404 - before the ticket table is ever read.
     */
    @Test
    void foreignOrUnknownEvent_answersEvent404WithoutReadingTickets() throws Exception {
        long bookingId = saveBooking(EVENT_ID);
        String code = issueTicket(bookingId, EVENT_ID, "Parterre A 1", "Guest One");
        when(eventServiceClient.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER"))
                .thenThrow(new EventNotFoundException(EVENT_ID));

        String body = mockMvc.perform(checkIn(EVENT_ID, code))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain(code, "Guest One", "Parterre A 1");
    }

    /** N6: an unreachable event-service is 503 and provably leaves the ticket VALID and untouched. */
    @Test
    void eventServiceDown_answers503AndLeavesTheTicketValid() throws Exception {
        long bookingId = saveBooking(EVENT_ID);
        String code = issueTicket(bookingId, EVENT_ID, "Parterre A 1", "Guest One");
        when(eventServiceClient.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER"))
                .thenThrow(new ServiceUnavailableException("Event service is unavailable"));

        mockMvc.perform(checkIn(EVENT_ID, code))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Service Unavailable"));

        Ticket ticket = reload(code);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.VALID);
        assertThat(ticket.getCheckedInAt()).isNull();
        assertThat(ticket.getCheckedInBy()).isNull();
    }

    /** Req 2.2: an authenticated non-organizer is refused before the event-service call, no leak. */
    @Test
    void nonOrganizerRole_answers403WithoutAnyTicketInfo() throws Exception {
        long bookingId = saveBooking(EVENT_ID);
        String code = issueTicket(bookingId, EVENT_ID, "Parterre A 1", "Guest One");

        String body = mockMvc.perform(post("/api/events/" + EVENT_ID + "/check-in")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\"}")
                        .header(USER_ID, OWNER)
                        .header(USER_ROLE, "CUSTOMER"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.requiredRole").value("ORGANIZER"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain(code, "Guest One", "Parterre A 1");
        verifyNoInteractions(eventServiceClient);
        assertThat(reload(code).getStatus()).isEqualTo(TicketStatus.VALID);
    }

    @Test
    void withoutIdentityHeader_answers401() throws Exception {
        mockMvc.perform(post("/api/events/" + EVENT_ID + "/check-in")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"whatever\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void blankCode_answers400() throws Exception {
        mockMvc.perform(post("/api/events/" + EVENT_ID + "/check-in")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"  \"}")
                        .header(USER_ID, OWNER)
                        .header(USER_ROLE, "ORGANIZER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Error"));
    }

    /**
     * N5: the code is the door credential. No log line the check-in flow produces - on success or
     * on the not-found answer - may carry it.
     */
    @Test
    void checkInFlow_neverLogsTheTicketCode() throws Exception {
        long bookingId = saveBooking(EVENT_ID);
        String code = issueTicket(bookingId, EVENT_ID, "Parterre A 1", "Guest One");
        String unknownCode = "never-issued-" + UUID.randomUUID();

        LoggerContext loggerContext = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger packageLogger = loggerContext.getLogger("com.example.tickets.booking");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        packageLogger.addAppender(appender);
        Level previousLevel = packageLogger.getLevel();
        packageLogger.setLevel(Level.DEBUG);
        try {
            mockMvc.perform(checkIn(EVENT_ID, code)).andExpect(status().isOk());
            mockMvc.perform(checkIn(EVENT_ID, unknownCode)).andExpect(status().isNotFound());
        } finally {
            packageLogger.detachAppender(appender);
            packageLogger.setLevel(previousLevel);
        }

        assertThat(appender.list).isNotEmpty();
        assertThat(appender.list).allSatisfy(event -> {
            String rendered = event.getFormattedMessage() + " "
                    + java.util.Arrays.toString(event.getArgumentArray());
            assertThat(rendered).doesNotContain(code, unknownCode);
        });
    }
}
