package com.example.tickets.booking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Writes the tickets of a paid reservation (req 2.1, #230). One row per booked seat, or one per
 * admission for a reservation made by ticket count (assumption 5), all {@link TicketStatus#VALID}
 * and each carrying a fresh code from {@link TicketCodeGenerator} so nothing about the holder can be
 * derived from it (req 2.2). The guest name is the display name the gateway injected for the payer -
 * stored on the ticket, never part of the code.
 *
 * <p>Idempotent by design (req 2.5): a booking that already owns tickets is left untouched, so a
 * retried payment can never print a second set. The caller owns the transaction; this class only
 * writes inside it, which is what makes a rolled-back payment produce no tickets at all (N2).
 */
@Service
class TicketIssuer {

    private static final Logger log = LoggerFactory.getLogger(TicketIssuer.class);

    private final TicketRepository ticketRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final TicketCodeGenerator codeGenerator;
    private final Clock clock;

    TicketIssuer(TicketRepository ticketRepository, BookingSeatRepository bookingSeatRepository,
                 TicketCodeGenerator codeGenerator, Clock clock) {
        this.ticketRepository = ticketRepository;
        this.bookingSeatRepository = bookingSeatRepository;
        this.codeGenerator = codeGenerator;
        this.clock = clock;
    }

    /**
     * Issues the tickets of a just-confirmed booking, or does nothing when it already has them.
     *
     * @param guestName display name of the payer, written to {@code guest_name}; never used for a code
     * @return the tickets created, empty when the booking already had tickets
     */
    List<Ticket> issueTickets(Booking booking, String guestName) {
        long bookingId = booking.getId();
        if (ticketRepository.existsByBookingId(bookingId)) {
            log.info("Tickets already issued for bookingId={} - skipping re-issuance", bookingId);
            return List.of();
        }

        LocalDateTime issuedAt = LocalDateTime.now(clock);
        List<Ticket> tickets = seatLabelsOf(booking).stream()
                .map(seatLabel -> new Ticket(null, codeGenerator.generate(), bookingId, booking.getEventId(),
                        seatLabel, TicketStatus.VALID, issuedAt, null, null, guestName))
                .toList();
        if (tickets.isEmpty()) {
            return tickets;
        }

        List<Ticket> saved = ticketRepository.saveAll(tickets);
        log.info("Issued {} ticket(s) for bookingId={} event={}", saved.size(), bookingId, booking.getEventId());
        return saved;
    }

    /**
     * One label per booked seat (sector, row and number, e.g. {@code West A 12}) for a seat
     * reservation, {@code null} entries for a ticket-count one, which has no seats to name
     * (assumption 5).
     */
    private List<String> seatLabelsOf(Booking booking) {
        List<BookingSeat> seats = bookingSeatRepository.findByBookingIdOrderByIdAsc(booking.getId());
        if (!seats.isEmpty()) {
            return seats.stream().map(TicketIssuer::seatLabel).toList();
        }
        int admissions = booking.getTickets() != null ? booking.getTickets() : 0;
        return Collections.nCopies(admissions, (String) null);
    }

    /** Seat position from the snapshot stored at booking time, skipping whatever was never known. */
    private static String seatLabel(BookingSeat seat) {
        List<String> parts = new ArrayList<>();
        if (seat.getSectorName() != null && !seat.getSectorName().isBlank()) {
            parts.add(seat.getSectorName().trim());
        }
        if (seat.getRowLabel() != null && !seat.getRowLabel().isBlank()) {
            parts.add(seat.getRowLabel().trim());
        }
        if (seat.getNumber() != null) {
            parts.add(String.valueOf(seat.getNumber()));
        }
        return parts.isEmpty() ? null : String.join(" ", parts);
    }
}
