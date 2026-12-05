package com.example.tickets.event;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findByEventId(Long eventId);

    long countByEventIdAndStatus(Long eventId, SeatStatus status);
}
