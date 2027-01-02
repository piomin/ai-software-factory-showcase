package com.example.tickets.booking;

import java.math.BigDecimal;
import java.util.List;

/**
 * Answer of a successful seat hold (#131): the hold reference booking-service stores with the
 * booked seats so it can sell or release exactly them later, the seats with their prices and the
 * sum of those prices, which becomes the booking amount. Mirrors event-service's response, so no
 * unexpected JSON appears while deserializing.
 */
record SeatHoldResponse(String holdId,
                        List<SeatHoldSeatResponse> seats,
                        BigDecimal totalAmount) {
}
