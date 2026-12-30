package com.example.tickets.booking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/**
 * Cancels a reservation and returns it to the event service (req 4.1-4.3, 5.2): the booked seats of
 * a seat reservation are released by their hold, the ticket count of a legacy one by the counter. A
 * pending reservation releases and moves straight to CANCELLED with no money moved; a confirmed
 * reservation additionally refunds its SUCCESS payment in full by flipping the internal Payment
 * record to REFUNDED (same amount/currency, no external gateway). The whole flow runs inside a
 * pessimistically-locked transaction so concurrent cancels on the same booking serialize and a
 * payment can never be refunded twice (req 4.3).
 *
 * <p>{@link #cancelForEventSweep(long)} exposes the same state transitions to the internal event
 * cancellation sweep (#122), one booking per transaction, sharing the single-refund rule through
 * {@link #refundOnCancellation(Booking)}.
 */
@Service
class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final SeatHoldCoordinator seatHoldCoordinator;
    private final TicketRepository ticketRepository;
    private final EventServiceClient eventServiceClient;

    BookingService(BookingRepository bookingRepository, PaymentRepository paymentRepository,
                   SeatHoldCoordinator seatHoldCoordinator, TicketRepository ticketRepository,
                   EventServiceClient eventServiceClient) {
        this.bookingRepository = bookingRepository;
        this.paymentRepository = paymentRepository;
        this.seatHoldCoordinator = seatHoldCoordinator;
        this.ticketRepository = ticketRepository;
        this.eventServiceClient = eventServiceClient;
    }

    /**
     * Central ownership check (#142, req 3.4 / assumption 4): loads a booking and refuses it unless
     * the caller is the recorded owner. A missing row, a legacy row without an owner (customer id
     * NULL) and a row owned by somebody else all raise the very same {@link
     * BookingNotFoundException}, so probing who owns an existing id cannot be distinguished from
     * probing an id that does not exist.
     *
     * <p>Callers must run this inside a transaction when {@code forUpdate} is true - the pessimistic
     * lock of {@link BookingRepository#findByIdForUpdate(long)} needs one; the user-facing cancel
     * and payment flows already have it.
     */
    Booking requireOwnedBooking(long bookingId, Long customerId, boolean forUpdate) {
        Booking booking = (forUpdate
                ? bookingRepository.findByIdForUpdate(bookingId)
                : bookingRepository.findById(bookingId))
                .orElseThrow(() -> new BookingNotFoundException(bookingId));
        if (booking.getCustomerId() == null || !booking.getCustomerId().equals(customerId)) {
            // Deliberately the same error as for an unknown id: never reveal that the row exists.
            throw new BookingNotFoundException(bookingId);
        }
        return booking;
    }

    /**
     * The tickets of the caller's own confirmed reservation (#237, req 4.1, assumption 6), each with
     * the event data read <em>live</em> from event-service rather than a booking-time snapshot.
     * Ownership runs first, through {@link #requireOwnedBooking(long, Long, boolean)}: an id owned by
     * another customer, a legacy booking without an owner and an unknown id all raise the identical
     * {@link BookingNotFoundException} -> 404, so neither the existence of a foreign booking nor its
     * tickets is ever revealed (req 4.4). Only a CONFIRMED booking has tickets; any other status of
     * the caller's own booking is a 409. The ticket codes are returned here - the owner may see them -
     * but are deliberately never logged (N5).
     */
    @Transactional(readOnly = true)
    List<BookingTicketResponse> ticketsFor(long bookingId, Long customerId) {
        Booking booking = requireOwnedBooking(bookingId, customerId, false);
        if (booking.getStatus() != Booking.Status.CONFIRMED) {
            throw new BookingNotConfirmedException("tickets exist only for a confirmed reservation");
        }
        List<Ticket> tickets = ticketRepository.findByBookingId(bookingId);
        if (tickets.isEmpty()) {
            return List.of();
        }
        BookingTicketResponse.TicketEventResponse event =
                BookingTicketResponse.TicketEventResponse.from(eventServiceClient.getEvent(booking.getEventId()));
        // N5: only the count is logged, never a code.
        log.debug("Served {} tickets for bookingId={}", tickets.size(), bookingId);
        return tickets.stream()
                .map(ticket -> new BookingTicketResponse(ticket.getCode(), ticket.getStatus(),
                        ticket.getSeatLabel(), event))
                .toList();
    }

    @Transactional
    Booking cancel(long bookingId, Long customerId) {
        Booking booking = requireOwnedBooking(bookingId, customerId, true);

        switch (booking.getStatus()) {
            case CANCELLED -> throw new PaymentConflictException("reservation is already cancelled");
            case EXPIRED -> throw new PaymentConflictException("reservation is expired");
            case PENDING_PAYMENT -> {
                releaseReservation(booking);
                booking.setStatus(Booking.Status.CANCELLED);
                log.info("Cancelled pending bookingId={} (no refund)", bookingId);
            }
            case CONFIRMED -> cancelConfirmed(booking);
        }
        return booking;
    }

    private void cancelConfirmed(Booking booking) {
        long bookingId = booking.getId();
        Refund refund = refundOnCancellation(booking);
        switch (refund.outcome()) {
            case ALREADY_REFUNDED -> throw new PaymentConflictException("payment already refunded");
            case NO_PAYMENT -> {
                // Legacy confirmed reservation (Assumption 4): no payment record, release and cancel only.
                releaseReservation(booking);
                booking.setStatus(Booking.Status.CANCELLED);
                log.info("Cancelled legacy confirmed bookingId={} (no payment record)", bookingId);
            }
            case REFUNDED -> {
                releaseReservation(booking);
                booking.setStatus(Booking.Status.CANCELLED);
                log.info("Refunded bookingId={} amount={} (full refund)", bookingId, refund.amount());
            }
        }
    }

    /**
     * The single-refund rule (req 4.3), shared by the user-facing cancel and the internal event
     * sweep (#122) so the "at most one refund" check exists exactly once: an already REFUNDED
     * payment is never refunded twice. The caller decides what the {@link RefundOutcome#ALREADY_REFUNDED}
     * result means - the user-facing cancel rejects it with 409, the sweep skips the booking.
     *
     * <p>Must run inside a transaction: the flip of the SUCCESS payment to REFUNDED is only flushed
     * with it.
     */
    Refund refundOnCancellation(Booking booking) {
        long bookingId = booking.getId();
        List<Payment> refunded = paymentRepository.findByBookingIdAndStatus(bookingId, Payment.Status.REFUNDED);
        if (!refunded.isEmpty()) {
            return new Refund(RefundOutcome.ALREADY_REFUNDED, refunded.get(0).getAmount());
        }

        List<Payment> payments = paymentRepository.findByBookingIdAndStatus(bookingId, Payment.Status.SUCCESS);
        if (payments.isEmpty()) {
            return new Refund(RefundOutcome.NO_PAYMENT, null);
        }

        Payment payment = payments.get(0);
        payment.setStatus(Payment.Status.REFUNDED);
        return new Refund(RefundOutcome.REFUNDED, payment.getAmount());
    }

    /**
     * What cancelling the CONFIRMED booking's payment did.
     *
     * @param amount the refunded amount for {@link #REFUNDED}, the existing refund for
     *               {@link #ALREADY_REFUNDED}, {@code null} for {@link #NO_PAYMENT}
     */
    record Refund(RefundOutcome outcome, BigDecimal amount) {
    }

    enum RefundOutcome {
        /** A SUCCESS payment was flipped to REFUNDED in full. */
        REFUNDED,
        /** Confirmed booking without any payment row (legacy, assumption 4) - nothing to refund. */
        NO_PAYMENT,
        /** A REFUNDED payment already exists; refunding again is forbidden (req 4.3). */
        ALREADY_REFUNDED
    }

    /** What the internal event sweep did (or deliberately did not do) with a single booking. */
    enum EventSweepOutcome {
        CANCELLED_PENDING,
        REFUNDED_AND_CANCELLED,
        CANCELLED_LEGACY,
        SKIPPED_EXPIRED,
        ALREADY_CANCELLED,
        SKIPPED_ALREADY_REFUNDED
    }

    /**
     * Per-booking unit of the internal event sweep (req 5.2-5.5): cancels a PENDING_PAYMENT
     * reservation, refunds plus cancels a CONFIRMED one, and leaves EXPIRED and CANCELLED rows
     * untouched. It runs in its <em>own</em> transaction so one failing booking - typically a ticket
     * release the event service cannot answer - rolls back only that booking, leaving it in its old
     * status so a retry can finish it, while everything processed before stays committed (N3). The
     * booking is locked pessimistically, exactly like the user-facing cancel.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    EventSweepOutcome cancelForEventSweep(long bookingId) {
        Booking booking = bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> new BookingNotFoundException(bookingId));

        return switch (booking.getStatus()) {
            case CANCELLED -> EventSweepOutcome.ALREADY_CANCELLED;
            case EXPIRED -> EventSweepOutcome.SKIPPED_EXPIRED;
            case PENDING_PAYMENT -> {
                releaseReservation(booking);
                booking.setStatus(Booking.Status.CANCELLED);
                log.info("Event sweep cancelled pending bookingId={} (no refund)", bookingId);
                yield EventSweepOutcome.CANCELLED_PENDING;
            }
            case CONFIRMED -> cancelConfirmedForSweep(booking);
        };
    }

    private EventSweepOutcome cancelConfirmedForSweep(Booking booking) {
        long bookingId = booking.getId();
        Refund refund = refundOnCancellation(booking);
        if (refund.outcome() == RefundOutcome.ALREADY_REFUNDED) {
            // The user-facing cancel always cancels the booking together with the refund, so this
            // combination should not exist. Releasing the tickets again could double-refund the pool
            // and refunding again is forbidden, so the booking is left as it is: the sweep reports
            // complete=false and event-service retries, which will keep reporting it until somebody
            // fixes the row manually.
            log.warn("Booking {} has a REFUNDED payment of {} but is still CONFIRMED - skipping it, "
                    + "no further refund is possible and manual correction is required", bookingId, refund.amount());
            return EventSweepOutcome.SKIPPED_ALREADY_REFUNDED;
        }
        releaseReservation(booking);
        booking.setStatus(Booking.Status.CANCELLED);
        if (refund.outcome() == RefundOutcome.REFUNDED) {
            log.info("Event sweep refunded bookingId={} amount={} (full refund)", bookingId, refund.amount());
            return EventSweepOutcome.REFUNDED_AND_CANCELLED;
        }
        log.info("Event sweep cancelled legacy confirmed bookingId={} (no payment record)", bookingId);
        return EventSweepOutcome.CANCELLED_LEGACY;
    }

    /**
     * Returns the reservation to event-service before the status is flipped: by the seat hold the
     * booking carries when it has one, by the ticket counter for a legacy booking (req 5.2). A
     * failing call aborts the transaction, so the booking keeps its old status and a retry can
     * finish it - seats are never released twice for one booking.
     */
    private void releaseReservation(Booking booking) {
        seatHoldCoordinator.release(booking);
    }
}
