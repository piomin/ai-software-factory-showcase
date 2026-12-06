package com.example.tickets.event;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

@Schema(name = "SeatMapSeatResponse", description = "A single seat of an event's seating plan")
public record SeatMapSeatResponse(
        @Schema(description = "Seat identifier", example = "10") Long id,
        @Schema(description = "Sector the seat belongs to", example = "1") Long sectorId,
        @Schema(description = "Name of the seat's sector", example = "Standard") String sectorName,
        @Schema(description = "Row label", example = "A") String row,
        @Schema(description = "Seat number within the row", example = "1") int number,
        @Schema(description = "Current status of the seat", example = "FREE") SeatStatus status,
        @Schema(description = "Price of the seat, taken from its sector", example = "50.00") BigDecimal price) {

    static SeatMapSeatResponse from(Seat seat, Sector sector) {
        return new SeatMapSeatResponse(
                seat.getId(),
                seat.getSectorId(),
                sector == null ? null : sector.getName(),
                seat.getRowLabel(),
                seat.getNumber(),
                seat.getStatus(),
                sector == null ? null : sector.getPrice());
    }
}
