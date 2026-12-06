package com.example.tickets.booking;

import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Applies the seat-level state changes of a reservation on event-service (req 5.2/5.3, #156):
 * releasing and selling the seats by the hold reference they were taken under, read from this
 * service's own {@code booking_seats} rows. A booking without such rows is a legacy reservation made
 * by ticket count (assumption 5) and keeps using the ticket-counter calls.
 *
 * <p>This is the only place that turns a booking into the seat calls, so cancel, expiry and payment
 * all agree on which reservation belongs to a booking. It never reads event data: the hold
 * reference is booking-service's own column and the only thing event-service needs to hear (N2).
 */
@Service
class SeatHoldCoordinator {

    private final BookingSeatRepository bookingSeatRepository;
    private final EventServiceClient eventServiceClient;

    SeatHoldCoordinator(BookingSeatRepository bookingSeatRepository, EventServiceClient eventServiceClient) {
        this.bookingSeatRepository = bookingSeatRepository;
        this.eventServiceClient = eventServiceClient;
    }

    /**
     * The hold the booking's seats were taken under, or {@code null} when the booking was made by
     * ticket count and never held a seat. All seats of one booking share a single hold, because
     * they are always held as one set.
     */
    String holdReferenceOf(Booking booking) {
        if (booking.getId() == null) {
            return null;
        }
        List<BookingSeat> seats = bookingSeatRepository.findByBookingIdOrderByIdAsc(booking.getId());
        return seats.isEmpty() ? null : seats.get(0).getHoldReference();
    }

    /** Frees the reservation: the held seats when there is a hold, the ticket counter otherwise. */
    void release(Booking booking) {
        String holdId = holdReferenceOf(booking);
        if (holdId != null) {
            eventServiceClient.releaseSeats(booking.getEventId(), holdId);
        } else {
            eventServiceClient.releaseTickets(booking.getEventId(), booking.getTickets());
        }
    }

    /**
     * Turns the reservation into a sold one. A ticket-count reservation has nothing to sell: its
     * counter was already moved when the reservation was taken, so this is a no-op for it.
     */
    void sell(Booking booking) {
        String holdId = holdReferenceOf(booking);
        if (holdId != null) {
            eventServiceClient.sellSeats(booking.getEventId(), holdId);
        }
    }
}
