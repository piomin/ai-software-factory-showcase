package com.example.tickets.booking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Internal payment simulation (N4): no external gateway is called. A card that is invalid or the
 * documented test-decline number ending in {@code 0002} is declined; every other valid card is
 * approved. Guards and the check-and-insert run inside one pessimistically-locked transaction so
 * concurrent submits cannot double charge (req 3.4). An approved payment also issues the booking's
 * tickets in that same transaction (#230, req 2.1), which is what keeps declined, expired and
 * rolled-back reservations ticket-free (req 2.4, N2). The request DTO is never logged; only the
 * booking id, amount and last four digits are (N1).
 */
@Service
class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private static final String DECLINE_LAST4 = "0002";

    private final BookingService bookingService;
    private final PaymentRepository paymentRepository;
    private final SeatHoldCoordinator seatHoldCoordinator;
    private final TicketIssuer ticketIssuer;
    private final Clock clock;

    PaymentService(BookingService bookingService, PaymentRepository paymentRepository,
                   SeatHoldCoordinator seatHoldCoordinator, TicketIssuer ticketIssuer, Clock clock) {
        this.bookingService = bookingService;
        this.paymentRepository = paymentRepository;
        this.seatHoldCoordinator = seatHoldCoordinator;
        this.ticketIssuer = ticketIssuer;
        this.clock = clock;
    }

    /** Pays without a display name in the request, so the ticket holder name falls back to the booking. */
    @Transactional
    PaymentResponse pay(long bookingId, Long customerId, PaymentRequest request) {
        return pay(bookingId, customerId, null, request);
    }

    /**
     * Records one payment attempt and, when it is approved, confirms the booking and issues its
     * tickets - all inside this single pessimistically-locked transaction.
     *
     * @param customerName display name from the gateway's {@code X-Customer-Name} header, used as the
     *                     guest name of the issued tickets; may be null
     */
    @Transactional
    PaymentResponse pay(long bookingId, Long customerId, String customerName, PaymentRequest request) {
        Booking booking = bookingService.requireOwnedBooking(bookingId, customerId, true);

        guardReservation(booking);

        if (paymentRepository.existsSuccessByBookingId(bookingId)) {
            throw new PaymentConflictException("reservation already paid");
        }

        CardNumber card = CardNumber.of(request.cardNumber());
        Payment.Status status = DECLINE_LAST4.equals(card.last4())
                ? Payment.Status.DECLINED
                : Payment.Status.SUCCESS;

        Payment payment = paymentRepository.save(new Payment(
                null, bookingId, booking.getAmount(), status, LocalDateTime.now(clock), card.last4()));

        if (status == Payment.Status.SUCCESS) {
            // Seats are sold before the booking is confirmed (req 5.3): when event-service refuses
            // the sell, this transaction rolls back - the payment is not recorded either and the
            // seats stay HELD. A DECLINED card never touches the seats, they are only freed by
            // cancel or the expiry run (req 4.4).
            seatHoldCoordinator.sell(booking);
            booking.setStatus(Booking.Status.CONFIRMED);
            // Tickets are minted in this very transaction (req 2.1, N2): a booking that stays
            // PENDING_PAYMENT, an expired one or an all-declined retry therefore owns no ticket at
            // all (req 2.4), and a rollback after the sell - or after issuance - leaves zero rows
            // behind. TicketIssuer skips a booking that already has tickets, so a retried approved
            // payment cannot print a second set (req 2.5). Neither codes nor the guest name are
            // logged (N5).
            ticketIssuer.issueTickets(booking, guestNameOf(booking, customerId, customerName));
        }

        log.info("Payment bookingId={} status={} amount={} cardLast4={}",
                bookingId, status, booking.getAmount(), card.last4());
        return PaymentResponse.from(payment);
    }

    /**
     * Ticket holder name: the gateway's {@code X-Customer-Name} of this request, falling back to the
     * name the booking was created with (the same header at booking time) and finally to the default
     * {@link BookingController} uses for a request without that header.
     */
    private static String guestNameOf(Booking booking, Long customerId, String customerName) {
        if (customerName != null && !customerName.isBlank()) {
            return customerName;
        }
        if (booking.getCustomerName() != null && !booking.getCustomerName().isBlank()) {
            return booking.getCustomerName();
        }
        return "Customer " + customerId;
    }

    @Transactional(readOnly = true)
    List<PaymentResponse> history(long bookingId, Long customerId) {
        bookingService.requireOwnedBooking(bookingId, customerId, false);
        return paymentRepository.findByBookingId(bookingId).stream()
                .map(PaymentResponse::from)
                .toList();
    }

    private void guardReservation(Booking booking) {
        if (booking.getStatus() != Booking.Status.PENDING_PAYMENT) {
            throw new PaymentConflictException(
                    "reservation is already " + booking.getStatus().name().toLowerCase());
        }
        LocalDateTime expiresAt = booking.getExpiresAt();
        if (expiresAt != null && expiresAt.isBefore(LocalDateTime.now(clock))) {
            throw new PaymentConflictException("reservation expired");
        }
    }
}
