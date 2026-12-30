package com.example.tickets.booking;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties =
        "spring.datasource.url=jdbc:h2:mem:cancelctrl;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000")
class BookingCancelTest {

    private static final Instant FIXED_INSTANT = Instant.parse("2026-01-01T10:00:00Z");
    private static final LocalDateTime NOW = LocalDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
    private static final long EVENT_ID = 500L;
    private static final String CUSTOMER_ID = "X-Customer-Id";
    private static final long OWNER = 600L;
    private static final long OTHER_CUSTOMER = 601L;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private TicketRepository ticketRepository;

    @Autowired
    private TicketCodeGenerator ticketCodeGenerator;

    @Autowired
    private BookingService bookingService;

    @MockitoBean
    private EventServiceClient eventServiceClient;

    @MockitoBean
    private java.time.Clock clock;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        org.mockito.Mockito.when(clock.instant()).thenReturn(FIXED_INSTANT);
        org.mockito.Mockito.when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }

    private Booking save(Booking booking) {
        return bookingRepository.save(booking);
    }

    private Booking pending(String amount) {
        return owned(new Booking(null, EVENT_ID, "Customer", 2, Booking.Status.PENDING_PAYMENT,
                new BigDecimal(amount), NOW, NOW.plusMinutes(15)));
    }

    private Booking confirmed(String amount) {
        return owned(new Booking(null, EVENT_ID, "Customer", 2, Booking.Status.CONFIRMED,
                new BigDecimal(amount), NOW, NOW.plusMinutes(15)));
    }

    private Booking owned(Booking booking) {
        booking.setCustomerId(OWNER);
        return booking;
    }

    private long successPayment(long bookingId, String amount) {
        return paymentRepository.save(new Payment(null, bookingId, new BigDecimal(amount),
                Payment.Status.SUCCESS, NOW, "1234")).getId();
    }

    private Ticket ticket(long bookingId, TicketStatus status, String seatLabel) {
        LocalDateTime checkedInAt = status == TicketStatus.USED ? NOW.minusMinutes(5) : null;
        Long checkedInBy = status == TicketStatus.USED ? 9L : null;
        return ticketRepository.save(new Ticket(null, ticketCodeGenerator.generate(), bookingId,
                EVENT_ID, seatLabel, status, NOW, checkedInAt, checkedInBy, "Guest " + seatLabel));
    }

    @Test
    void cancel_pending_releasesTicketsAndCancelsWithoutPayment() throws Exception {
        Booking booking = save(pending("30.00"));

        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(booking.getId()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        verify(eventServiceClient).releaseTickets(EVENT_ID, 2);
        assertThat(bookingRepository.findById(booking.getId()).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.CANCELLED);
        assertThat(paymentRepository.findByBookingId(booking.getId())).isEmpty();
    }

    @Test
    void cancel_confirmed_refundsFullAmountOnce_thenSecondCancelConflict() throws Exception {
        Booking booking = save(confirmed("30.00"));
        long paymentId = successPayment(booking.getId(), "30.00");

        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        verify(eventServiceClient).releaseTickets(EVENT_ID, 2);

        Payment payment = paymentRepository.findById(paymentId).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(Payment.Status.REFUNDED);
        assertThat(payment.getAmount()).isEqualByComparingTo("30.00");

        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Payment Conflict"))
                .andExpect(jsonPath("$.detail").value("reservation is already cancelled"));

        List<Payment> payments = paymentRepository.findByBookingId(booking.getId());
        assertThat(payments).hasSize(1);
        assertThat(payments.get(0).getStatus()).isEqualTo(Payment.Status.REFUNDED);
        verify(eventServiceClient, times(1)).releaseTickets(EVENT_ID, 2);
    }

    /**
     * Req 3.1: cancelling a confirmed reservation voids every VALID ticket of the booking in the
     * same transaction that cancels and refunds it.
     */
    @Test
    void cancel_confirmed_voidsValidTicketsAndRefunds() throws Exception {
        Booking booking = save(confirmed("30.00"));
        long paymentId = successPayment(booking.getId(), "30.00");
        ticket(booking.getId(), TicketStatus.VALID, "A1");
        ticket(booking.getId(), TicketStatus.VALID, "A2");

        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(bookingRepository.findById(booking.getId()).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.CANCELLED);
        assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus())
                .isEqualTo(Payment.Status.REFUNDED);
        List<Ticket> tickets = ticketRepository.findByBookingId(booking.getId());
        assertThat(tickets).hasSize(2)
                .allSatisfy(t -> assertThat(t.getStatus()).isEqualTo(TicketStatus.VOID));
    }

    /**
     * Negative case (req 3.2): a single USED ticket refuses the cancel with 409 Problem Details.
     * Nothing is refunded, the booking stays CONFIRMED and no ticket changes - the VALID one in
     * particular is not voided.
     */
    @Test
    void cancel_confirmedWithUsedTicket_returns409AndRefundsNothing() throws Exception {
        Booking booking = save(confirmed("30.00"));
        long paymentId = successPayment(booking.getId(), "30.00");
        ticket(booking.getId(), TicketStatus.USED, "A1");
        Ticket valid = ticket(booking.getId(), TicketStatus.VALID, "A2");

        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Ticket Already Used"))
                .andExpect(jsonPath("$.detail").value("a ticket has already been used"));

        assertThat(bookingRepository.findById(booking.getId()).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.CONFIRMED);
        assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus())
                .isEqualTo(Payment.Status.SUCCESS);
        List<Ticket> tickets = ticketRepository.findByBookingId(booking.getId());
        assertThat(tickets).hasSize(2);
        assertThat(ticketRepository.findById(valid.getId()).orElseThrow().getStatus())
                .isEqualTo(TicketStatus.VALID);
        assertThat(tickets).anySatisfy(t -> assertThat(t.getStatus()).isEqualTo(TicketStatus.USED));
        verify(eventServiceClient, never()).releaseTickets(EVENT_ID, 2);
    }

    @Test
    void cancel_confirmedWithAlreadyRefundedPayment_returns409() throws Exception {
        Booking booking = save(confirmed("30.00"));
        paymentRepository.save(new Payment(null, booking.getId(), new BigDecimal("30.00"),
                Payment.Status.REFUNDED, NOW, "1234"));

        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Payment Conflict"))
                .andExpect(jsonPath("$.detail").value("payment already refunded"));

        assertThat(bookingRepository.findById(booking.getId()).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.CONFIRMED);
    }

    @Test
    void cancel_confirmedWithoutPayment_releasesTicketsAndCancelsNoPaymentRows() throws Exception {
        Booking legacy = save(owned(new Booking(null, EVENT_ID, "Legacy User", 5, Booking.Status.CONFIRMED)));

        mockMvc.perform(post("/api/bookings/" + legacy.getId() + "/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        verify(eventServiceClient).releaseTickets(EVENT_ID, 5);
        assertThat(paymentRepository.findByBookingId(legacy.getId())).isEmpty();
    }

    @Test
    void cancel_expired_returns409ReservationExpired() throws Exception {
        Booking expired = save(owned(new Booking(null, EVENT_ID, "Customer", 2, Booking.Status.EXPIRED,
                new BigDecimal("30.00"), NOW, NOW.minusMinutes(1))));

        mockMvc.perform(post("/api/bookings/" + expired.getId() + "/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Payment Conflict"))
                .andExpect(jsonPath("$.detail").value("reservation is expired"));
    }

    @Test
    void cancel_alreadyCancelled_returns409AlreadyCancelled() throws Exception {
        Booking cancelled = save(owned(new Booking(null, EVENT_ID, "Customer", 2, Booking.Status.CANCELLED,
                new BigDecimal("30.00"), NOW, NOW.plusMinutes(15))));

        mockMvc.perform(post("/api/bookings/" + cancelled.getId() + "/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Payment Conflict"))
                .andExpect(jsonPath("$.detail").value("reservation is already cancelled"));
    }

    @Test
    void cancel_unknownBooking_returns404() throws Exception {
        mockMvc.perform(post("/api/bookings/987654/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Booking Not Found"))
                .andExpect(jsonPath("$.detail").value("Booking not found for id: 987654"));
    }

    /**
     * Negative case (req 3.4, issue #142): cancelling another customer's booking answers with the
     * same 404 Problem Details an unknown id produces and leaves the booking untouched.
     */
    @Test
    void cancel_otherCustomer_returns404IdenticalToUnknownIdAndLeavesBookingUntouched() throws Exception {
        Booking booking = save(pending("30.00"));

        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .header(CUSTOMER_ID, OTHER_CUSTOMER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Booking Not Found"))
                .andExpect(jsonPath("$.detail").value("Booking not found for id: " + booking.getId()));

        assertThat(bookingRepository.findById(booking.getId()).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.PENDING_PAYMENT);
        verify(eventServiceClient, never()).releaseTickets(EVENT_ID, 2);
    }

    /**
     * Negative case (issue #142): a booking written before ownership existed has no owner, so no
     * caller can cancel it - not even the person who used it before ownership was introduced.
     */
    @Test
    void cancel_legacyOwnerlessBooking_returns404ForEveryone() throws Exception {
        Booking legacy = save(new Booking(null, EVENT_ID, "Legacy User", 5, Booking.Status.CONFIRMED));

        mockMvc.perform(post("/api/bookings/" + legacy.getId() + "/cancel")
                        .header(CUSTOMER_ID, OWNER)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Booking Not Found"))
                .andExpect(jsonPath("$.detail").value("Booking not found for id: " + legacy.getId()));

        assertThat(bookingRepository.findById(legacy.getId()).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.CONFIRMED);
        verify(eventServiceClient, never()).releaseTickets(EVENT_ID, 5);
    }

    @Test
    void cancel_missingCustomerIdHeader_returns401AndLeavesBookingUntouched() throws Exception {
        Booking booking = save(pending("30.00"));

        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.detail").value("Missing required header: X-Customer-Id"));

        assertThat(bookingRepository.findById(booking.getId()).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.PENDING_PAYMENT);
    }

    @Test
    void cancel_concurrentDoubleCancel_refundsAndReleasesOnce() throws Exception {
        Booking booking = save(confirmed("30.00"));
        long paymentId = successPayment(booking.getId(), "30.00");
        long id = booking.getId();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        java.util.concurrent.Callable<Throwable> task = () -> {
            start.await();
            try {
                bookingService.cancel(id, OWNER);
                return null;
            } catch (RuntimeException ex) {
                return ex;
            }
        };
        Future<Throwable> first = pool.submit(task);
        Future<Throwable> second = pool.submit(task);
        start.countDown();
        Throwable firstError = first.get(15, TimeUnit.SECONDS);
        Throwable secondError = second.get(15, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(bookingRepository.findById(id).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.CANCELLED);
        List<Payment> payments = paymentRepository.findByBookingId(id);
        assertThat(payments).hasSize(1);
        assertThat(payments.get(0).getId()).isEqualTo(paymentId);
        assertThat(payments.get(0).getStatus()).isEqualTo(Payment.Status.REFUNDED);

        List<Throwable> errors = Arrays.asList(firstError, secondError);
        assertThat(errors.stream().filter(Objects::isNull).count()).isEqualTo(1);
        assertThat(errors.stream().filter(Objects::nonNull).findFirst().orElseThrow())
                .isInstanceOf(PaymentConflictException.class);
        verify(eventServiceClient, times(1)).releaseTickets(EVENT_ID, 2);
    }
}
