package com.example.tickets.booking;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Ticket issuance through the payment flow (#230, req 2.1, 2.4, 2.5, N2): tickets are minted inside
 * the pay transaction, so an approved card produces exactly one VALID ticket per seat or per
 * admission, while a declined, expired or rolled-back payment leaves none behind and a retried
 * payment cannot print a second set. Runs against its own in-memory database so ids and ticket rows
 * never collide with the other test classes.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentTicketIssuanceTest {

    /** Own database per run: no id or ticket row can collide with another test class or agent. */
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:ticketissue-"
                + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000");
    }

    private static final Instant FIXED_INSTANT = Instant.parse("2026-01-01T10:00:00Z");
    private static final LocalDateTime NOW = LocalDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
    private static final LocalDateTime ACTIVE_EXPIRES_AT = LocalDateTime.of(2026, 1, 1, 10, 30);
    private static final LocalDateTime EXPIRED_EXPIRES_AT = LocalDateTime.of(2026, 1, 1, 9, 0);

    private static final long EVENT_ID = 500L;
    private static final long OWNER = 750L;
    private static final String CUSTOMER_ID = "X-Customer-Id";
    private static final String CUSTOMER_NAME = "X-Customer-Name";
    private static final String GUEST = "ada.lovelace@example.com";
    private static final String HOLD_ID = "hold-t1";

    private static final String SUCCESS_CARD = "4111111111111234";
    private static final String DECLINE_CARD = "4000000000000002";
    private static final String RETRY_CARD = "5555555555554444";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private BookingSeatRepository bookingSeatRepository;

    @Autowired
    private PaymentRepository paymentRepository;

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
        whenClockIsFixed();
    }

    private void whenClockIsFixed() {
        when(clock.instant()).thenReturn(FIXED_INSTANT);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }

    private long savePendingBooking(int tickets, LocalDateTime expiresAt) {
        Booking booking = new Booking(null, EVENT_ID, "Customer " + OWNER, tickets,
                Booking.Status.PENDING_PAYMENT, new BigDecimal("85.00"), NOW, expiresAt);
        booking.setCustomerId(OWNER);
        return bookingRepository.save(booking).getId();
    }

    /** Two seat rows under one hold - what the create flow stores for a seat booking. */
    private long savePendingSeatBooking(int seats) {
        long bookingId = savePendingBooking(seats, ACTIVE_EXPIRES_AT);
        for (int number = 1; number <= seats; number++) {
            bookingSeatRepository.save(new BookingSeat(null, bookingId, 500L + number, "Parterre", "A",
                    number, new BigDecimal("42.50"), HOLD_ID));
        }
        return bookingId;
    }

    private String pay(long bookingId, String cardNumber, String customerName) throws Exception {
        var request = post("/api/bookings/" + bookingId + "/payments")
                .header(CUSTOMER_ID, OWNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"cardNumber": "%s", "holderName": "ignored", "expiry": "12/28", "cvv": "123"}
                        """.formatted(cardNumber));
        if (customerName != null) {
            request.header(CUSTOMER_NAME, customerName);
        }
        return mockMvc.perform(request).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void pay_seatBookingApproved_issuesOneValidTicketPerSeatWithDistinctCodes() throws Exception {
        long bookingId = savePendingSeatBooking(2);

        pay(bookingId, SUCCESS_CARD, GUEST);

        List<Ticket> tickets = ticketRepository.findByBookingId(bookingId);
        assertThat(tickets).hasSize(2);
        assertThat(tickets).allSatisfy(ticket -> {
            assertThat(ticket.getStatus()).isEqualTo(TicketStatus.VALID);
            assertThat(ticket.getBookingId()).isEqualTo(bookingId);
            assertThat(ticket.getEventId()).isEqualTo(EVENT_ID);
            assertThat(ticket.getGuestName()).isEqualTo(GUEST);
            assertThat(ticket.getIssuedAt()).isEqualTo(NOW);
            assertThat(ticket.getCheckedInAt()).isNull();
            assertThat(ticket.getCheckedInBy()).isNull();
        });
        assertThat(tickets).extracting(Ticket::getSeatLabel).containsExactly("Parterre A 1", "Parterre A 2");
        assertThat(tickets).extracting(Ticket::getCode).doesNotHaveDuplicates()
                .allSatisfy(code -> assertThat(code).hasSize(TicketCodeGenerator.CODE_LENGTH));
    }

    @Test
    void pay_ticketCountBookingApproved_issuesOneTicketPerAdmission() throws Exception {
        long bookingId = savePendingBooking(3, ACTIVE_EXPIRES_AT);

        pay(bookingId, SUCCESS_CARD, GUEST);

        List<Ticket> tickets = ticketRepository.findByBookingId(bookingId);
        assertThat(tickets).hasSize(3)
                .allSatisfy(ticket -> {
                    assertThat(ticket.getSeatLabel()).isNull();
                    assertThat(ticket.getStatus()).isEqualTo(TicketStatus.VALID);
                });
        assertThat(tickets).extracting(Ticket::getCode).doesNotHaveDuplicates();
    }

    /**
     * Req 2.5: a declined card issues nothing, the retry that is approved issues exactly one set, and
     * the blocked second payment does not add a ticket - even though the payment rows accumulate.
     */
    @Test
    void pay_declinedThenApproved_issuesExactlyOneSetOfTickets() throws Exception {
        long bookingId = savePendingBooking(2, ACTIVE_EXPIRES_AT);

        pay(bookingId, DECLINE_CARD, GUEST);
        assertThat(ticketRepository.findByBookingId(bookingId)).isEmpty();

        pay(bookingId, RETRY_CARD, GUEST);
        List<Ticket> issued = ticketRepository.findByBookingId(bookingId);
        assertThat(issued).hasSize(2).allSatisfy(ticket ->
                assertThat(ticket.getStatus()).isEqualTo(TicketStatus.VALID));

        mockMvc.perform(post("/api/bookings/" + bookingId + "/payments")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"cardNumber": "%s", "holderName": "ignored", "expiry": "12/28", "cvv": "123"}
                                """.formatted(SUCCESS_CARD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("reservation is already confirmed"));

        assertThat(ticketRepository.findByBookingId(bookingId)).extracting(Ticket::getCode)
                .containsExactlyInAnyOrderElementsOf(issued.stream().map(Ticket::getCode).toList());
        assertThat(paymentRepository.findByBookingId(bookingId)).hasSize(2);
    }

    /**
     * Negative case (req 2.4): nothing is issued while the booking is not paid - an expired
     * reservation is refused and keeps zero tickets.
     */
    @Test
    void pay_expiredReservation_issuesNoTickets() throws Exception {
        long bookingId = savePendingBooking(2, EXPIRED_EXPIRES_AT);

        mockMvc.perform(post("/api/bookings/" + bookingId + "/payments")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"cardNumber": "%s", "holderName": "ignored", "expiry": "12/28", "cvv": "123"}
                                """.formatted(SUCCESS_CARD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("reservation expired"));

        assertThat(ticketRepository.findByBookingId(bookingId)).isEmpty();
        assertThat(paymentRepository.findByBookingId(bookingId)).isEmpty();
    }

    /**
     * Negative case (req 2.4, N2): when event-service refuses to sell the seats the whole pay
     * transaction rolls back, so neither payment, confirmation nor tickets survive - the caller can
     * retry and still gets exactly one set.
     */
    @Test
    void pay_sellFails_rollsBackPaymentAndIssuesNoTickets() throws Exception {
        long bookingId = savePendingSeatBooking(2);
        doThrow(new ServiceUnavailableException("Event service is unavailable"))
                .when(eventServiceClient).sellSeats(EVENT_ID, HOLD_ID);

        mockMvc.perform(post("/api/bookings/" + bookingId + "/payments")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"cardNumber": "%s", "holderName": "ignored", "expiry": "12/28", "cvv": "123"}
                                """.formatted(SUCCESS_CARD)))
                .andExpect(status().isServiceUnavailable());

        assertThat(ticketRepository.findByBookingId(bookingId)).isEmpty();
        assertThat(paymentRepository.findByBookingId(bookingId)).isEmpty();
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.PENDING_PAYMENT);
    }

    /**
     * Req 2.2: the code is the secret holders show at the gate, so no fragment of the guest's name or
     * e-mail may appear in it, and it must not leak into the payment response either.
     */
    @Test
    void pay_ticketCodesCarryNoPersonalDataAndAreNotExposedInTheResponse() throws Exception {
        long bookingId = savePendingBooking(2, ACTIVE_EXPIRES_AT);

        String body = pay(bookingId, SUCCESS_CARD, GUEST);

        List<Ticket> tickets = ticketRepository.findByBookingId(bookingId);
        assertThat(tickets).hasSize(2).allSatisfy(ticket -> assertThat(ticket.getCode())
                .matches("^[A-Za-z0-9_-]+$")
                .doesNotContain("@", ".", "lovelace", "example", "customer"));
        assertThat(tickets).extracting(Ticket::getGuestName).containsOnly(GUEST);
        assertThat(body).doesNotContain(GUEST);
        tickets.forEach(ticket -> assertThat(body).doesNotContain(ticket.getCode()));
    }

    /** Without the name header the ticket falls back to the name the booking was created with. */
    @Test
    void pay_withoutNameHeader_usesTheNameStoredOnTheBooking() throws Exception {
        long bookingId = savePendingBooking(1, ACTIVE_EXPIRES_AT);

        pay(bookingId, SUCCESS_CARD, null);

        assertThat(ticketRepository.findByBookingId(bookingId))
                .extracting(Ticket::getGuestName).containsOnly("Customer " + OWNER);
    }
}
