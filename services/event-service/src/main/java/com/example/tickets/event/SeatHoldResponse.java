package com.example.tickets.event;

import java.math.BigDecimal;
import java.util.List;

/**
 * Result of a seat hold: the generated hold reference that booking-service keeps until it sells or
 * releases the seats, the held seats with their prices and the sum of those prices.
 */
public record SeatHoldResponse(String holdId,
                               List<SeatHoldSeatResponse> seats,
                               BigDecimal totalAmount) {
}
