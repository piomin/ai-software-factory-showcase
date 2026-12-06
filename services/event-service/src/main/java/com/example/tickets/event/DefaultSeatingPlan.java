package com.example.tickets.event;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * The default seating plan every freshly created event gets (issue #175): one sector named
 * {@value #SECTOR_NAME} priced with the event's own ticket price and one {@code FREE} seat per
 * requested ticket, laid out in rows of {@value #SEATS_PER_ROW} with seat numbers 1..10 inside a row.
 * The row labels follow the sequence of the {@code V6__generate_default_plans.sql} migration - A, B,
 * ... Z, then AA, AB ... - so a plan generated at creation time and one migrated by that migration
 * look the same in the seat map.
 */
final class DefaultSeatingPlan {

    static final String SECTOR_NAME = "Sector A";
    static final int SEATS_PER_ROW = 10;

    private DefaultSeatingPlan() {
    }

    /** The single sector of a new plan, named {@value #SECTOR_NAME} and priced like the event. */
    static Sector newSector(Long eventId, BigDecimal price) {
        return new Sector(eventId, SECTOR_NAME, price);
    }

    /**
     * The {@code capacity} seats of a new plan, all {@code FREE} and without a hold reference, numbered
     * 1..10 within their row and spread over the rows of the plan.
     */
    static List<Seat> newSeats(Long eventId, Sector sector, int capacity) {
        List<Seat> seats = new ArrayList<>(capacity);
        for (int index = 0; index < capacity; index++) {
            seats.add(new Seat(eventId, sector, rowLabel(index / SEATS_PER_ROW), index % SEATS_PER_ROW + 1));
        }
        return seats;
    }

    /**
     * The label of the zero-based {@code rowIndex} exactly as the V6 migration derives it: single
     * letters A-Z for the first 26 rows, then two letters AA-ZZ, then three letters AAA onwards.
     */
    static String rowLabel(int rowIndex) {
        if (rowIndex < 26) {
            return String.valueOf((char) ('A' + rowIndex));
        }
        if (rowIndex < 26 + 676) {
            int index = rowIndex - 26;
            return "" + (char) ('A' + index / 26) + (char) ('A' + index % 26);
        }
        int index = rowIndex - 26 - 676;
        return "" + (char) ('A' + index / 676)
                + (char) ('A' + (index % 676) / 26)
                + (char) ('A' + index % 26);
    }
}
