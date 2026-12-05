package com.example.tickets.event;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SectorRepository extends JpaRepository<Sector, Long> {

    List<Sector> findByEventId(Long eventId);

    long countByEventId(Long eventId);
}
