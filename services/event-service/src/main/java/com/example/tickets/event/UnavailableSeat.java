package com.example.tickets.event;

/**
 * A requested seat that could not be held, with the status it currently has. Projection target of
 * the query that runs after a bulk hold updated fewer rows than requested, and part of the
 * problem details of the resulting 409.
 */
public record UnavailableSeat(Long id,
                              String sectorName,
                              String row,
                              int number,
                              SeatStatus status) {
}
