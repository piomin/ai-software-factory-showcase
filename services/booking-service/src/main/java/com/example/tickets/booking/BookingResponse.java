package com.example.tickets.booking;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * A booking as the API exposes it. {@code seats} and {@code holdReference} are filled for
 * seat-based bookings only: a reservation made by ticket count (assumption 5) answers with an
 * empty seat list and no hold reference, exactly as before issue #150.
 */
public record BookingResponse(Long id,
                              Long eventId,
                              String customerName,
                              Long customerId,
                              @Schema(description = "Number of tickets; equals the number of booked seats for a seat booking")
                              Integer tickets,
                              String status,
                              BigDecimal amount,
                              LocalDateTime expiresAt,
                              @Schema(description = "Booked seats, empty for a booking made by ticket count")
                              List<SeatResponse> seats,
                              @Schema(description = "Event-service hold reference behind the booked seats; null for a booking made by ticket count",
                                      nullable = true)
                              String holdReference) {

    static BookingResponse from(Booking booking, List<BookingSeat> bookedSeats) {
        List<BookingSeat> seats = bookedSeats != null ? bookedSeats : List.of();
        return new BookingResponse(
                booking.getId(),
                booking.getEventId(),
                booking.getCustomerName(),
                booking.getCustomerId(),
                booking.getTickets(),
                booking.getStatus() != null ? booking.getStatus().name() : null,
                booking.getAmount(),
                booking.getExpiresAt(),
                seats.stream().map(SeatResponse::from).toList(),
                seats.isEmpty() ? null : seats.get(0).getHoldReference());
    }
}
