package com.example.tickets.booking;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TicketRepository extends JpaRepository<Ticket, Long> {

    Optional<Ticket> findByCode(String code);

    List<Ticket> findByBookingId(long bookingId);

    List<Ticket> findByBookingIdAndStatus(long bookingId, TicketStatus status);

    List<Ticket> findByEventId(long eventId);

    boolean existsByBookingId(long bookingId);
}
