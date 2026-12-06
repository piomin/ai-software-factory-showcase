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
 * concurrent submits cannot double charge (req 3.4). The request DTO is never logged; only the
 * booking id, amount and last four digits are (N1).
 */
@Service
class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private static final String DECLINE_LAST4 = "0002";

    private final BookingService bookingService;
    private final PaymentRepository paymentRepository;
    private final SeatHoldCoordinator seatHoldCoordinator;
    private final Clock clock;

    PaymentService(BookingService bookingService, PaymentRepository paymentRepository,
                   SeatHoldCoordinator seatHoldCoordinator, Clock clock) {
        this.bookingService = bookingService;
        this.paymentRepository = paymentRepository;
        this.seatHoldCoordinator = seatHoldCoordinator;
        this.clock = clock;
    }

    @Transactional
    PaymentResponse pay(long bookingId, Long customerId, PaymentRequest request) {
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
        }

        log.info("Payment bookingId={} status={} amount={} cardLast4={}",
                bookingId, status, booking.getAmount(), card.last4());
        return PaymentResponse.from(payment);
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
