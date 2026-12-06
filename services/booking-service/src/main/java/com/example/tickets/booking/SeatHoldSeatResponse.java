package com.example.tickets.booking;

import java.math.BigDecimal;

/**
 * One seat of a {@link SeatHoldResponse}, mirroring the fields event-service returns after the
 * hold, including the {@code status} booking-service does not use but must tolerate.
 */
record SeatHoldSeatResponse(Long id,
                            String sectorName,
                            String row,
                            int number,
                            BigDecimal price,
                            String status) {
}
