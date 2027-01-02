package com.example.tickets.event;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(name = "SeatMapResponse", description = "The whole seating plan of an event in a single response")
public record SeatMapResponse(
        @Schema(description = "Event the plan belongs to", example = "1") Long eventId,
        @Schema(description = "Sectors of the plan") List<SeatMapSectorResponse> sectors,
        @Schema(description = "Seats of the plan, up to 2000 in one response") List<SeatMapSeatResponse> seats) {
}
