package com.example.tickets.event;

import java.math.BigDecimal;

/**
 * One seat of a successful hold. Doubles as the projection target of the seat query that runs
 * right after the bulk hold, so the answer reflects what the database really holds.
 */
public record SeatHoldSeatResponse(Long id,
                                   String sectorName,
                                   String row,
                                   int number,
                                   BigDecimal price,
                                   SeatStatus status) {
}
