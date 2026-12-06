package com.example.tickets.booking;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/**
 * One booked seat as the API exposes it (req 4.5): where it is and what it cost, plus the
 * event-service seat id it was booked under.
 */
@Schema(description = "One seat of a seat-based booking")
public record SeatResponse(
        @Schema(description = "Id of the seat in event-service") Long seatId,
        @Schema(description = "Sector the seat sits in, as named at booking time") String sectorName,
        @Schema(description = "Row label of the seat") String row,
        @Schema(description = "Seat number inside the row") Integer number,
        @Schema(description = "Price paid for this single seat") BigDecimal price) {

    static SeatResponse from(BookingSeat seat) {
        return new SeatResponse(
                seat.getSeatId(),
                seat.getSectorName(),
                seat.getRowLabel(),
                seat.getNumber(),
                seat.getPrice());
    }
}
