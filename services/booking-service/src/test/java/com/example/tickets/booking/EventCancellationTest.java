package com.example.tickets.booking;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The internal sweep that cancels and refunds every reservation of an event (req 5.2-5.5, N2-N4),
 * driven through {@code POST /internal/reservations/cancel-event/{eventId}} against a real H2 schema
 * with the event service mocked. Mixed rows (pending, confirmed with a SUCCESS payment, legacy
 * confirmed without one, expired, already cancelled) plus one booking of a different event that must
 * not be touched.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties =
        "spring.datasource.url=jdbc:h2:mem:eventcancel;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000")
class EventCancellationTest {

    private static final Instant FIXED_INSTANT = Instant.parse("2026-01-01T10:00:00Z");
    private static final LocalDateTime NOW = LocalDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
    private static final long EVENT_ID = 900L;
    private static final long OTHER_EVENT_ID = 901L;
    private static final long STRANDED_EVENT_ID = 902L;

    private static final int PENDING_TICKETS = 2;
    private static final int CONFIRMED_TICKETS = 3;
    private static final int LEGACY_TICKETS = 5;
    private static final int EXPIRED_TICKETS = 1;
    private static final int CANCELLED_TICKETS = 4;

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

    @MockitoBean
    private EventServiceClient eventServiceClient;

    @MockitoBean
    private Clock clock;

    private MockMvc mockMvc;

    private Booking pending;
    private Booking confirmed;
    private Booking legacy;
    private Booking expired;
    private Booking cancelled;
    private Booking unrelated;
    private Ticket confirmedValidTicket;
    private Ticket confirmedUsedTicket;
    private long successPaymentId;
    private long paymentCountBefore;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        Mockito.when(clock.instant()).thenReturn(FIXED_INSTANT);
        Mockito.when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        ticketRepository.deleteAll();
        paymentRepository.deleteAll();
        bookingRepository.deleteAll();
        seedMixedBookings();
    }

    /**
     * One booking per status of {@link #EVENT_ID} plus a PENDING_PAYMENT booking of another event.
     * Ticket counts differ so the mocked release calls can be told apart.
     */
    private void seedMixedBookings() {
        pending = bookingRepository.save(new Booking(null, EVENT_ID, "Pending", PENDING_TICKETS,
                Booking.Status.PENDING_PAYMENT, new BigDecimal("30.00"), NOW, NOW.plusMinutes(15)));
        confirmed = bookingRepository.save(new Booking(null, EVENT_ID, "Confirmed", CONFIRMED_TICKETS,
                Booking.Status.CONFIRMED, new BigDecimal("45.00"), NOW, NOW.plusMinutes(15)));
        successPaymentId = paymentRepository.save(new Payment(null, confirmed.getId(),
                new BigDecimal("45.00"), Payment.Status.SUCCESS, NOW, "1234")).getId();
        // Req 3.3 seeding: the confirmed booking holds one VALID and one USED ticket so the sweep
        // can be checked to void the first and leave the second untouched.
        confirmedValidTicket = ticketRepository.save(new Ticket(null, ticketCodeGenerator.generate(),
                confirmed.getId(), EVENT_ID, "A1", TicketStatus.VALID, NOW, null, null, "Ada Lovelace"));
        confirmedUsedTicket = ticketRepository.save(new Ticket(null, ticketCodeGenerator.generate(),
                confirmed.getId(), EVENT_ID, "A2", TicketStatus.USED, NOW, NOW.minusMinutes(5), 9L,
                "Grace Hopper"));
        legacy = bookingRepository.save(new Booking(null, EVENT_ID, "Legacy User", LEGACY_TICKETS,
                Booking.Status.CONFIRMED));
        expired = bookingRepository.save(new Booking(null, EVENT_ID, "Expired", EXPIRED_TICKETS,
                Booking.Status.EXPIRED, new BigDecimal("15.00"), NOW, NOW.minusMinutes(1)));
        cancelled = bookingRepository.save(new Booking(null, EVENT_ID, "Cancelled", CANCELLED_TICKETS,
                Booking.Status.CANCELLED, new BigDecimal("60.00"), NOW, NOW.plusMinutes(15)));
        unrelated = bookingRepository.save(new Booking(null, OTHER_EVENT_ID, "Other Event", PENDING_TICKETS,
                Booking.Status.PENDING_PAYMENT, new BigDecimal("30.00"), NOW, NOW.plusMinutes(15)));
        paymentCountBefore = paymentRepository.count();
    }

    private ResultActions sweep(long eventId) throws Exception {
        return mockMvc.perform(post("/internal/reservations/cancel-event/" + eventId))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
    }

    @Test
    void cancelEvent_mixedBookings_cancelsRefundsAndCountsTheRest() throws Exception {
        sweep(EVENT_ID)
                .andExpect(jsonPath("$.eventId").value(EVENT_ID))
                .andExpect(jsonPath("$.cancelledPending").value(1))
                .andExpect(jsonPath("$.refunded").value(1))
                .andExpect(jsonPath("$.skippedExpired").value(1))
                .andExpect(jsonPath("$.alreadyCancelled").value(1))
                .andExpect(jsonPath("$.complete").value(true));

        assertThat(statusOf(pending)).isEqualTo(Booking.Status.CANCELLED);
        assertThat(statusOf(confirmed)).isEqualTo(Booking.Status.CANCELLED);
        assertThat(statusOf(legacy)).isEqualTo(Booking.Status.CANCELLED);
        assertThat(statusOf(cancelled)).isEqualTo(Booking.Status.CANCELLED);
        assertThat(statusOf(unrelated)).isEqualTo(Booking.Status.PENDING_PAYMENT);

        // Exactly one REFUNDED payment, in full, and no new payment rows anywhere.
        List<Payment> confirmedPayments = paymentRepository.findByBookingId(confirmed.getId());
        assertThat(confirmedPayments).hasSize(1);
        assertThat(confirmedPayments.get(0).getId()).isEqualTo(successPaymentId);
        assertThat(confirmedPayments.get(0).getStatus()).isEqualTo(Payment.Status.REFUNDED);
        assertThat(confirmedPayments.get(0).getAmount()).isEqualByComparingTo("45.00");
        assertThat(paymentRepository.count()).isEqualTo(paymentCountBefore);
        assertThat(paymentRepository.findByBookingId(pending.getId())).isEmpty();
        assertThat(paymentRepository.findByBookingId(legacy.getId())).isEmpty();

        // Req 3.3: the sweep refunds despite the USED ticket, voids the VALID one, keeps the
        // USED one USED (the check-in record must survive the event cancellation).
        assertThat(ticketRepository.findById(confirmedValidTicket.getId()).orElseThrow().getStatus())
                .isEqualTo(TicketStatus.VOID);
        assertThat(ticketRepository.findById(confirmedUsedTicket.getId()).orElseThrow().getStatus())
                .isEqualTo(TicketStatus.USED);

        // Tickets released once per cancelled booking with its own count, nothing for expired,
        // already cancelled or the booking of the other event.
        verify(eventServiceClient).releaseTickets(EVENT_ID, PENDING_TICKETS);
        verify(eventServiceClient).releaseTickets(EVENT_ID, CONFIRMED_TICKETS);
        verify(eventServiceClient).releaseTickets(EVENT_ID, LEGACY_TICKETS);
        verify(eventServiceClient, never()).releaseTickets(EVENT_ID, EXPIRED_TICKETS);
        verify(eventServiceClient, never()).releaseTickets(EVENT_ID, CANCELLED_TICKETS);
        verify(eventServiceClient, never()).releaseTickets(eq(OTHER_EVENT_ID), anyInt());
        verify(eventServiceClient, times(3)).releaseTickets(eq(EVENT_ID), anyInt());
    }

    /**
     * The EXPIRED row is left exactly as it was: its tickets went back to the pool when it expired
     * (req 5.1), so a second release would hand out tickets twice.
     */
    @Test
    void cancelEvent_expiredBooking_isLeftUntouched() throws Exception {
        sweep(EVENT_ID).andExpect(jsonPath("$.skippedExpired").value(1));

        Booking untouched = bookingRepository.findById(expired.getId()).orElseThrow();
        assertThat(untouched.getStatus()).isEqualTo(Booking.Status.EXPIRED);
        assertThat(untouched.getTickets()).isEqualTo(EXPIRED_TICKETS);
        assertThat(untouched.getAmount()).isEqualByComparingTo("15.00");
        assertThat(untouched.getExpiresAt()).isEqualTo(NOW.minusMinutes(1));
        verify(eventServiceClient, never()).releaseTickets(EVENT_ID, EXPIRED_TICKETS);
    }

    /**
     * Idempotency (req 5.5): the second call refunds nothing, releases nothing and reports every
     * processed booking as already cancelled.
     */
    @Test
    void cancelEvent_secondCall_refundsNothingAndReportsAlreadyCancelled() throws Exception {
        sweep(EVENT_ID).andExpect(jsonPath("$.complete").value(true));
        reset(eventServiceClient);

        sweep(EVENT_ID)
                .andExpect(jsonPath("$.cancelledPending").value(0))
                .andExpect(jsonPath("$.refunded").value(0))
                .andExpect(jsonPath("$.skippedExpired").value(1))
                .andExpect(jsonPath("$.alreadyCancelled").value(4))
                .andExpect(jsonPath("$.complete").value(true));

        assertThat(paymentRepository.count()).isEqualTo(paymentCountBefore);
        assertThat(paymentRepository.findByBookingIdAndStatus(confirmed.getId(), Payment.Status.REFUNDED))
                .hasSize(1);
        assertThat(paymentRepository.findByBookingIdAndStatus(confirmed.getId(), Payment.Status.SUCCESS))
                .isEmpty();
        verifyNoInteractions(eventServiceClient);
    }

    /**
     * N3: one booking whose ticket release fails is rolled back on its own while the others stay
     * committed, the sweep reports complete=false with HTTP 200, and a retry finishes it.
     */
    @Test
    void cancelEvent_releaseFails_returnsIncompleteAndRetryFinishesThatBooking() throws Exception {
        doThrow(new ServiceUnavailableException("event-service is down"))
                .when(eventServiceClient).releaseTickets(EVENT_ID, CONFIRMED_TICKETS);

        sweep(EVENT_ID)
                .andExpect(jsonPath("$.cancelledPending").value(1))
                .andExpect(jsonPath("$.refunded").value(0))
                .andExpect(jsonPath("$.skippedExpired").value(1))
                .andExpect(jsonPath("$.alreadyCancelled").value(1))
                .andExpect(jsonPath("$.complete").value(false));

        // The failed booking keeps its money untouched; everything processed before stays committed.
        assertThat(statusOf(confirmed)).isEqualTo(Booking.Status.CONFIRMED);
        assertThat(paymentRepository.findById(successPaymentId).orElseThrow().getStatus())
                .isEqualTo(Payment.Status.SUCCESS);
        assertThat(statusOf(pending)).isEqualTo(Booking.Status.CANCELLED);
        assertThat(statusOf(legacy)).isEqualTo(Booking.Status.CANCELLED);

        doNothing().when(eventServiceClient).releaseTickets(EVENT_ID, CONFIRMED_TICKETS);

        sweep(EVENT_ID)
                .andExpect(jsonPath("$.cancelledPending").value(0))
                .andExpect(jsonPath("$.refunded").value(1))
                .andExpect(jsonPath("$.skippedExpired").value(1))
                .andExpect(jsonPath("$.alreadyCancelled").value(3))
                .andExpect(jsonPath("$.complete").value(true));

        assertThat(statusOf(confirmed)).isEqualTo(Booking.Status.CANCELLED);
        assertThat(paymentRepository.count()).isEqualTo(paymentCountBefore);
        List<Payment> confirmedPayments = paymentRepository.findByBookingId(confirmed.getId());
        assertThat(confirmedPayments).hasSize(1);
        assertThat(confirmedPayments.get(0).getId()).isEqualTo(successPaymentId);
        assertThat(confirmedPayments.get(0).getStatus()).isEqualTo(Payment.Status.REFUNDED);
        // One failing attempt plus one successful retry, and the booking only flipped once.
        verify(eventServiceClient, times(2)).releaseTickets(EVENT_ID, CONFIRMED_TICKETS);
    }

    /**
     * Negative case: a CONFIRMED booking whose payment is already REFUNDED (only reachable through a
     * manual row change, the user-facing cancel cancels the booking with the refund) is skipped
     * instead of throwing, refunded nothing again, released nothing and makes the sweep incomplete.
     */
    @Test
    void cancelEvent_confirmedWithAlreadyRefundedPayment_skipsWithoutRefundingAgain() throws Exception {
        Booking stranded = bookingRepository.save(new Booking(null, STRANDED_EVENT_ID, "Stranded", 4,
                Booking.Status.CONFIRMED, new BigDecimal("60.00"), NOW, NOW.plusMinutes(15)));
        paymentRepository.save(new Payment(null, stranded.getId(), new BigDecimal("60.00"),
                Payment.Status.REFUNDED, NOW, "1234"));

        sweep(STRANDED_EVENT_ID)
                .andExpect(jsonPath("$.cancelledPending").value(0))
                .andExpect(jsonPath("$.refunded").value(0))
                .andExpect(jsonPath("$.skippedExpired").value(0))
                .andExpect(jsonPath("$.alreadyCancelled").value(0))
                .andExpect(jsonPath("$.complete").value(false));

        assertThat(bookingRepository.findById(stranded.getId()).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.CONFIRMED);
        List<Payment> payments = paymentRepository.findByBookingId(stranded.getId());
        assertThat(payments).hasSize(1);
        assertThat(payments.get(0).getStatus()).isEqualTo(Payment.Status.REFUNDED);
        verifyNoInteractions(eventServiceClient);
    }

    /**
     * Negative case: an event nobody ever booked is a complete sweep of nothing - all counters zero
     * and no ticket release at all.
     */
    @Test
    void cancelEvent_eventWithoutBookings_isCompleteWithZeroCounters() throws Exception {
        sweep(999_999L)
                .andExpect(jsonPath("$.cancelledPending").value(0))
                .andExpect(jsonPath("$.refunded").value(0))
                .andExpect(jsonPath("$.skippedExpired").value(0))
                .andExpect(jsonPath("$.alreadyCancelled").value(0))
                .andExpect(jsonPath("$.complete").value(true));

        verifyNoInteractions(eventServiceClient);
    }

    private Booking.Status statusOf(Booking booking) {
        return bookingRepository.findById(booking.getId()).orElseThrow().getStatus();
    }
}
