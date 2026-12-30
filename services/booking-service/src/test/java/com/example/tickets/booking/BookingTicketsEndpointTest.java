package com.example.tickets.booking;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Customer ticket list (#237, req 4.1, 4.4, N5, assumption 6): the owner of a CONFIRMED booking sees
 * every ticket with its code and the <em>current</em> event data fetched live from event-service,
 * while a foreign id and an unknown id collapse into the identical 404, and any other booking status
 * is a 409 without a ticket list. Runs on its own in-memory database so no id or ticket row can
 * collide with another test class.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BookingTicketsEndpointTest {

    /** Own database per run: no id or ticket row can collide with another test class or agent. */
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:ticketslist-"
                + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000");
    }

    private static final Instant FIXED_INSTANT = Instant.parse("2026-01-01T10:00:00Z");
    private static final LocalDateTime NOW = LocalDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
    private static final LocalDateTime STARTS_AT = LocalDateTime.of(2026, 6, 1, 19, 30);

    private static final long EVENT_ID = 700L;
    private static final long OWNER = 810L;
    private static final long OTHER_CUSTOMER = 811L;
    private static final String CUSTOMER_ID = "X-Customer-Id";

    /** Jackson (Boot 4) serializes LocalDateTime with explicit seconds, unlike toString(). */
    private static final String STARTS_AT_JSON = "2026-06-01T19:30:00";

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
        stubCurrentEvent();
    }

    private void stubCurrentEvent() {
        when(eventServiceClient.getEvent(EVENT_ID)).thenReturn(new EventDetails(EVENT_ID, "Jazz Evening",
                "Blue Note Club", "Warsaw", STARTS_AT.toLocalDate(), STARTS_AT, new BigDecimal("120.00")));
    }

    private long saveBooking(Booking.Status status, long customerId) {
        Booking booking = new Booking(null, EVENT_ID, "Customer " + customerId, 2, status,
                new BigDecimal("240.00"), NOW, NOW.plusMinutes(15));
        booking.setCustomerId(customerId);
        return bookingRepository.save(booking).getId();
    }

    /** One seated and one unseated ticket under the booking - seat label nullable (assumption 5). */
    private List<String> issueTwoTickets(long bookingId) {
        String codeOne = "c1-" + UUID.randomUUID();
        String codeTwo = "c2-" + UUID.randomUUID();
        ticketRepository.save(new Ticket(null, codeOne, bookingId, EVENT_ID, "Parterre A 1",
                TicketStatus.VALID, NOW, null, null, "Guest One"));
        ticketRepository.save(new Ticket(null, codeTwo, bookingId, EVENT_ID, null,
                TicketStatus.VALID, NOW, null, null, "Guest Two"));
        return List.of(codeOne, codeTwo);
    }

    @Test
    void ownerOfConfirmedBooking_getsEveryTicketWithCurrentEventData() throws Exception {
        long bookingId = saveBooking(Booking.Status.CONFIRMED, OWNER);
        List<String> codes = issueTwoTickets(bookingId);

        String body = mockMvc.perform(get("/api/bookings/" + bookingId + "/tickets").header(CUSTOMER_ID, OWNER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", org.hamcrest.Matchers.hasSize(2)))
                .andExpect(jsonPath("$[*].code").value(org.hamcrest.Matchers.containsInAnyOrder(
                        codes.get(0), codes.get(1))))
                .andExpect(jsonPath("$[*].status").value(org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.equalTo("VALID"))))
                .andExpect(jsonPath("$[*].event.name").value(org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.equalTo("Jazz Evening"))))
                .andExpect(jsonPath("$[*].event.venue").value(org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.equalTo("Blue Note Club"))))
                .andExpect(jsonPath("$[*].event.city").value(org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.equalTo("Warsaw"))))
                .andExpect(jsonPath("$[*].event.date").value(org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.equalTo(STARTS_AT.toLocalDate().toString()))))
                .andExpect(jsonPath("$[*].event.startsAt").value(org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.equalTo(STARTS_AT_JSON))))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("\"seat\":\"Parterre A 1\"", "\"seat\":null");
    }

    /**
     * Assumption 6: the answer shows what event-service reports NOW. Rename the event after issuance
     * and the ticket list carries the new name, not the one from booking time.
     */
    @Test
    void ownerOfConfirmedBooking_seesTheEventAsItIsNowNotAsBooked() throws Exception {
        long bookingId = saveBooking(Booking.Status.CONFIRMED, OWNER);
        issueTwoTickets(bookingId);
        stubCurrentEventRenamed();
        mockMvc.perform(get("/api/bookings/" + bookingId + "/tickets").header(CUSTOMER_ID, OWNER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].event.name").value("Jazz Evening - Late Set"));
    }

    private void stubCurrentEventRenamed() {
        when(eventServiceClient.getEvent(EVENT_ID)).thenReturn(new EventDetails(EVENT_ID,
                "Jazz Evening - Late Set", "Blue Note Club", "Warsaw", STARTS_AT.toLocalDate(),
                STARTS_AT, new BigDecimal("120.00")));
    }

    /**
     * Req 4.4: probing with a foreign id must not reveal that the row exists - the 404 body for
     * another customer's booking and for an id that was never issued are byte-identical.
     */
    @Test
    void foreignOwnerAndUnknownId_answerWithTheIdentical404() throws Exception {
        long bookingId = saveBooking(Booking.Status.CONFIRMED, OWNER);
        List<String> codes = issueTwoTickets(bookingId);

        MvcResult foreign = mockMvc.perform(
                        get("/api/bookings/" + bookingId + "/tickets").header(CUSTOMER_ID, OTHER_CUSTOMER))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Booking not found for id: " + bookingId))
                .andReturn();
        MvcResult unknown = mockMvc.perform(
                        get("/api/bookings/987654/tickets").header(CUSTOMER_ID, OTHER_CUSTOMER))
                .andExpect(status().isNotFound())
                .andReturn();

        String foreignBody = foreign.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String unknownBody = unknown.getResponse().getContentAsString(StandardCharsets.UTF_8);
        // Same as the #142 booking-read contract: identical title/status and the same detail shape;
        // only the id the caller already sent differs, so nothing about the stored row is revealed.
        assertThat(unknownBody.replace("987654", String.valueOf(bookingId))).isEqualTo(foreignBody);
        assertThat(foreignBody).doesNotContain(codes.get(0), codes.get(1));
    }

    /** Req 4.4: only a CONFIRMED booking has tickets; every other own status is a 409 with no list. */
    @ParameterizedTest
    @EnumSource(value = Booking.Status.class, names = {"PENDING_PAYMENT", "CANCELLED", "EXPIRED"})
    void ownBookingInOtherStatus_answers409WithoutATicketList(Booking.Status status) throws Exception {
        long bookingId = saveBooking(status, OWNER);

        mockMvc.perform(get("/api/bookings/" + bookingId + "/tickets").header(CUSTOMER_ID, OWNER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Booking Not Confirmed"))
                .andExpect(jsonPath("$.detail").value("tickets exist only for a confirmed reservation"));
    }

    @Test
    void withoutIdentityHeader_answers401() throws Exception {
        mockMvc.perform(get("/api/bookings/1/tickets"))
                .andExpect(status().isUnauthorized());
    }

    /**
     * N5: the code is the gate credential. It is the response body's right here, but no log line the
     * request produces may carry it - captured from the application loggers with debug enabled.
     */
    @Test
    void servedResponses_neverLogTheTicketCodes() throws Exception {
        long bookingId = saveBooking(Booking.Status.CONFIRMED, OWNER);
        List<String> codes = issueTwoTickets(bookingId);

        LoggerContext loggerContext = (LoggerContext) LoggerFactory.getILoggerFactory();
        List<Logger> loggers = List.of(
                loggerContext.getLogger("com.example.tickets.booking"),
                loggerContext.getLogger(BookingController.class),
                loggerContext.getLogger(BookingService.class),
                loggerContext.getLogger(EventServiceClient.class));
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        for (Logger logger : loggers) {
            logger.addAppender(appender);
        }
        Level previousLevel = loggerContext.getLogger("com.example.tickets.booking").getLevel();
        loggerContext.getLogger("com.example.tickets.booking").setLevel(Level.DEBUG);
        try {
            mockMvc.perform(get("/api/bookings/" + bookingId + "/tickets").header(CUSTOMER_ID, OWNER))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/bookings/" + bookingId + "/tickets").header(CUSTOMER_ID, OTHER_CUSTOMER))
                    .andExpect(status().isNotFound());
        } finally {
            for (Logger logger : loggers) {
                logger.detachAppender(appender);
            }
            loggerContext.getLogger("com.example.tickets.booking").setLevel(previousLevel);
        }

        assertThat(appender.list).isNotEmpty();
        assertThat(appender.list).allSatisfy(event -> {
            String rendered = event.getFormattedMessage() + " "
                    + java.util.Arrays.toString(event.getArgumentArray());
            assertThat(rendered).doesNotContain(codes.get(0), codes.get(1));
        });
    }
}
