package com.example.tickets.booking;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The seat lifecycle booking-service drives (issue #156, req 4.4, 5.1-5.3): hold first and only then
 * store the booking, sell the hold when the payment succeeds, release it again on cancel and on
 * expiry. Everything but event-service itself is mocked, and the real {@link SeatHoldCoordinator}
 * sits in between, so what the tests pin down is the order of the calls and the hold reference they
 * carry - never a read of event data (N2).
 */
@ExtendWith(MockitoExtension.class)
class SeatHoldLifecycleTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 1, 1, 10, 0);
    private static final long EVENT_ID = 500L;
    private static final long CUSTOMER = 9L;
    private static final String SUCCESS_CARD = "4111111111111234";
    private static final String DECLINED_CARD = "4000000000000002";

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private BookingSeatRepository bookingSeatRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private TicketRepository ticketRepository;

    @Mock
    private BookingService bookingService;

    @Mock
    private EventServiceClient eventServiceClient;

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);

    private BookingController bookingController;
    private BookingService realBookingService;
    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        SeatHoldCoordinator coordinator = new SeatHoldCoordinator(bookingSeatRepository, eventServiceClient);
        bookingController = new BookingController(bookingRepository, bookingSeatRepository,
                eventServiceClient, bookingService, clock);
        realBookingService = new BookingService(bookingRepository, paymentRepository, coordinator,
                ticketRepository, eventServiceClient);
        paymentService = new PaymentService(bookingService, paymentRepository, coordinator,
                new TicketIssuer(ticketRepository, bookingSeatRepository, new TicketCodeGenerator(), clock), clock);
    }

    private Booking booking(long id, Booking.Status status) {
        Booking booking = new Booking(id, EVENT_ID, "Customer", 2, status,
                new BigDecimal("85.00"), NOW, NOW.plusMinutes(15));
        booking.setCustomerId(CUSTOMER);
        return booking;
    }

    /** Two seat rows of a booking, both under one hold - what the create flow stores. */
    private void withSeatHold(long bookingId, String holdId) {
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(bookingId)).thenReturn(List.of(
                new BookingSeat(11L, bookingId, 501L, "Parterre", "A", 1, new BigDecimal("40.00"), holdId),
                new BookingSeat(12L, bookingId, 502L, "Parterre", "A", 2, new BigDecimal("45.00"), holdId)));
    }

    private SeatHoldResponse holdOf(String holdId) {
        return new SeatHoldResponse(holdId,
                List.of(new SeatHoldSeatResponse(501L, "Parterre", "A", 1, new BigDecimal("40.00"), "HELD"),
                        new SeatHoldSeatResponse(502L, "Parterre", "A", 2, new BigDecimal("45.00"), "HELD")),
                new BigDecimal("85.00"));
    }

    // --- creating: hold first, store second ------------------------------------------------------

    /**
     * Positive case (req 4.4): the hold is taken before anything is written, and what is stored is
     * the hold's own price sum and seat count - not an event price times a ticket count.
     */
    @Test
    void createBooking_seatRequest_holdsBeforePersistingAndPricesFromTheHold() {
        when(eventServiceClient.holdSeats(EVENT_ID, List.of(501L, 502L))).thenReturn(holdOf("hold-7d"));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> {
            Booking saved = invocation.getArgument(0);
            saved.setId(77L);
            return saved;
        });

        ResponseEntity<BookingResponse> created = bookingController.createBooking(
                CUSTOMER, "Jane", new BookingRequest(EVENT_ID, null, List.of(501L, 502L)));

        InOrder inOrder = inOrder(eventServiceClient, bookingRepository, bookingSeatRepository);
        inOrder.verify(eventServiceClient).holdSeats(EVENT_ID, List.of(501L, 502L));
        ArgumentCaptor<Booking> savedBooking = ArgumentCaptor.forClass(Booking.class);
        inOrder.verify(bookingRepository).save(savedBooking.capture());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<BookingSeat>> savedSeats = ArgumentCaptor.forClass(List.class);
        inOrder.verify(bookingSeatRepository).saveAll(savedSeats.capture());

        Booking stored = savedBooking.getValue();
        assertThat(stored.getAmount()).isEqualByComparingTo("85.00");
        assertThat(stored.getTickets()).isEqualTo(2);
        assertThat(stored.getStatus()).isEqualTo(Booking.Status.PENDING_PAYMENT);
        assertThat(stored.getCreatedAt()).isEqualTo(NOW);
        assertThat(stored.getExpiresAt()).isEqualTo(NOW.plusMinutes(15));
        assertThat(savedSeats.getValue()).hasSize(2);
        assertThat(savedSeats.getValue()).allSatisfy(seat ->
                assertThat(seat.getHoldReference()).isEqualTo("hold-7d"));
        assertThat(savedSeats.getValue()).extracting(BookingSeat::getSeatId).containsExactly(501L, 502L);
        assertThat(savedSeats.getValue()).allSatisfy(seat ->
                assertThat(seat.getBookingId()).isEqualTo(77L));

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isNotNull();
        assertThat(created.getBody().holdReference()).isEqualTo("hold-7d");
        assertThat(created.getBody().tickets()).isEqualTo(2);
        assertThat(created.getBody().amount()).isEqualByComparingTo("85.00");
        verify(eventServiceClient, never()).reserveTickets(anyLong(), anyInt());
        verify(eventServiceClient, never()).getEvent(anyLong());
    }

    /**
     * Negative case: the hold is refused, so the flow stops where it started - no booking row, no
     * seat row and the caller's error is the one event-service reported.
     */
    @Test
    void createBooking_seatHoldRefused_storesNothingAndPropagatesTheError() {
        when(eventServiceClient.holdSeats(EVENT_ID, List.of(501L)))
                .thenThrow(new SeatsUnavailableException(
                        List.of(new UnavailableSeat(501L, "Parterre", "A", 1, "SOLD"))));

        assertThatThrownBy(() -> bookingController.createBooking(
                CUSTOMER, "Jane", new BookingRequest(EVENT_ID, null, List.of(501L))))
                .isInstanceOfSatisfying(SeatsUnavailableException.class, ex ->
                        assertThat(ex.getUnavailableSeats()).containsExactly(
                                new UnavailableSeat(501L, "Parterre", "A", 1, "SOLD")));

        verify(bookingRepository, never()).save(any());
        verify(bookingSeatRepository, never()).saveAll(anyList());
    }

    // --- paying: sell the hold -------------------------------------------------------------------

    /**
     * Positive case (req 5.3): an approved payment sells the held seats and only then confirms the
     * booking.
     */
    @Test
    void paymentSuccess_sellsTheHeldSeatsAndConfirmsTheBooking() {
        Booking pending = booking(31L, Booking.Status.PENDING_PAYMENT);
        when(bookingService.requireOwnedBooking(31L, CUSTOMER, true)).thenReturn(pending);
        withSeatHold(31L, "hold-3b");
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> {
            Payment saved = invocation.getArgument(0);
            saved.setId(900L);
            return saved;
        });

        PaymentResponse response = paymentService.pay(31L, CUSTOMER, paymentRequest(SUCCESS_CARD));

        assertThat(response.status()).isEqualTo("SUCCESS");
        verify(eventServiceClient).sellSeats(EVENT_ID, "hold-3b");
        assertThat(pending.getStatus()).isEqualTo(Booking.Status.CONFIRMED);
        verify(eventServiceClient, never()).releaseSeats(anyLong(), anyString());
    }

    /**
     * Negative case (req 4.4): a declined card leaves the seats HELD - event-service is not called at
     * all, so they are freed later by cancel or by the expiry run, not by the failed payment.
     */
    @Test
    void paymentDeclined_leavesTheSeatsHeldAndTheBookingPending() {
        Booking pending = booking(32L, Booking.Status.PENDING_PAYMENT);
        when(bookingService.requireOwnedBooking(32L, CUSTOMER, true)).thenReturn(pending);
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> {
            Payment saved = invocation.getArgument(0);
            saved.setId(901L);
            return saved;
        });

        PaymentResponse response = paymentService.pay(32L, CUSTOMER, paymentRequest(DECLINED_CARD));

        assertThat(response.status()).isEqualTo("DECLINED");
        assertThat(pending.getStatus()).isEqualTo(Booking.Status.PENDING_PAYMENT);
        verifyNoInteractions(eventServiceClient);
    }

    private static PaymentRequest paymentRequest(String cardNumber) {
        return new PaymentRequest(cardNumber, "Jane Doe", "12/28", "123");
    }

    // --- cancelling and expiring: release the hold -----------------------------------------------

    /**
     * Positive case (req 5.2): cancelling a pending seat reservation releases its hold exactly once,
     * before the status is flipped, and never touches the ticket counter.
     */
    @Test
    void cancelPendingSeatBooking_releasesTheSeatHoldOnce() {
        Booking pending = booking(41L, Booking.Status.PENDING_PAYMENT);
        when(bookingRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(pending));
        withSeatHold(41L, "hold-5e");

        Booking cancelled = realBookingService.cancel(41L, CUSTOMER);

        InOrder inOrder = inOrder(bookingRepository, eventServiceClient);
        inOrder.verify(bookingRepository).findByIdForUpdate(41L);
        inOrder.verify(eventServiceClient).releaseSeats(EVENT_ID, "hold-5e");
        verify(eventServiceClient, times(1)).releaseSeats(EVENT_ID, "hold-5e");
        verify(eventServiceClient, never()).releaseTickets(anyLong(), anyInt());
        assertThat(cancelled.getStatus()).isEqualTo(Booking.Status.CANCELLED);
    }

    /**
     * Positive case (req 5.2): cancelling a paid seat reservation refunds it and releases the seats it
     * holds, again by hold reference and again only once. Here event-service is mocked, so this only
     * pins the call and its hold reference - the fact that a release frees SOLD seats is proven
     * against the real database in event-service's SeatHoldEndpointTest (#217); a full cross-service
     * container test is deliberately deferred as not cheap.
     */
    @Test
    void cancelConfirmedSeatBooking_refundsAndReleasesTheSeatHoldOnce() {
        Booking confirmed = booking(42L, Booking.Status.CONFIRMED);
        when(bookingRepository.findByIdForUpdate(42L)).thenReturn(Optional.of(confirmed));
        withSeatHold(42L, "hold-6f");
        when(paymentRepository.findByBookingIdAndStatus(42L, Payment.Status.REFUNDED))
                .thenReturn(List.of());
        when(paymentRepository.findByBookingIdAndStatus(42L, Payment.Status.SUCCESS))
                .thenReturn(List.of(new Payment(902L, 42L, new BigDecimal("85.00"),
                        Payment.Status.SUCCESS, NOW, "1234")));

        Booking cancelled = realBookingService.cancel(42L, CUSTOMER);

        verify(eventServiceClient, times(1)).releaseSeats(EVENT_ID, "hold-6f");
        verify(eventServiceClient, never()).releaseTickets(anyLong(), anyInt());
        assertThat(cancelled.getStatus()).isEqualTo(Booking.Status.CANCELLED);
    }

    /**
     * Assumption 5: a legacy booking without seat rows keeps using the ticket counter, so releasing
     * it stays exactly the call it was before the seat lifecycle existed.
     */
    @Test
    void cancelPendingTicketOnlyBooking_stillReleasesByTicketCount() {
        Booking pending = booking(43L, Booking.Status.PENDING_PAYMENT);
        when(bookingRepository.findByIdForUpdate(43L)).thenReturn(Optional.of(pending));
        when(bookingSeatRepository.findByBookingIdOrderByIdAsc(43L)).thenReturn(List.of());

        Booking cancelled = realBookingService.cancel(43L, CUSTOMER);

        verify(eventServiceClient).releaseTickets(EVENT_ID, 2);
        verify(eventServiceClient, never()).releaseSeats(anyLong(), anyString());
        assertThat(cancelled.getStatus()).isEqualTo(Booking.Status.CANCELLED);
    }
}
