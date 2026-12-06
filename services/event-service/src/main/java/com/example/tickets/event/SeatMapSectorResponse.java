package com.example.tickets.event;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

@Schema(name = "SeatMapSectorResponse", description = "A single sector of an event's seating plan")
public record SeatMapSectorResponse(
        @Schema(description = "Sector identifier", example = "1") Long id,
        @Schema(description = "Sector name", example = "Standard") String name,
        @Schema(description = "Price of a seat in this sector", example = "50.00") BigDecimal price) {

    static SeatMapSectorResponse from(Sector sector) {
        return new SeatMapSectorResponse(sector.getId(), sector.getName(), sector.getPrice());
    }
}
