package com.example.tickets.event;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface SectorRepository extends JpaRepository<Sector, Long> {

    List<Sector> findByEventId(Long eventId);

    /**
     * The sectors of an event oldest first, so the first one is the default sector the plan was created
     * with (issue #175) and the seat map of an event with several sectors stays stable across reads.
     */
    List<Sector> findByEventIdOrderByIdAsc(Long eventId);

    long countByEventId(Long eventId);

    /**
     * Removes every sector of an event in one statement and returns how many rows it deleted.
     * Deleting a draft has to clear the seats first, because {@code fk_seats_sector} keeps a seat
     * pointing at its sector (issue #228).
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM Sector sec WHERE sec.eventId = :eventId")
    int deleteAllByEventId(@Param("eventId") Long eventId);
}
