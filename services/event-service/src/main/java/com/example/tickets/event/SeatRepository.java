package com.example.tickets.event;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findByEventId(Long eventId);

    long countByEventIdAndStatus(Long eventId, SeatStatus status);

    @Query("""
            SELECT new com.example.tickets.event.SeatAvailability(
                    s.eventId,
                    COUNT(s.id),
                    SUM(CASE WHEN s.status = :freeStatus THEN 1L ELSE 0L END))
            FROM Seat s
            WHERE s.eventId IN :eventIds
            GROUP BY s.eventId
            """)
    List<SeatAvailability> countAvailabilityByEventIds(@Param("eventIds") Collection<Long> eventIds,
                                                       @Param("freeStatus") SeatStatus freeStatus);

    @Query("""
            SELECT new com.example.tickets.event.SeatAvailability(
                    s.eventId,
                    COUNT(s.id),
                    SUM(CASE WHEN s.status = :freeStatus THEN 1L ELSE 0L END))
            FROM Seat s
            WHERE s.eventId = :eventId
            GROUP BY s.eventId
            """)
    Optional<SeatAvailability> countAvailabilityByEventId(@Param("eventId") Long eventId,
                                                          @Param("freeStatus") SeatStatus freeStatus);

    @Query("""
            SELECT s.id FROM Seat s
            WHERE s.eventId = :eventId AND s.status = :status AND s.holdReference IS NULL
            ORDER BY s.id
            """)
    List<Long> findIdsByEventIdAndStatusWithoutHold(@Param("eventId") Long eventId,
                                                    @Param("status") SeatStatus status,
                                                    Pageable pageable);

    @Modifying
    @Transactional
    @Query("UPDATE Seat s SET s.status = :status WHERE s.id IN :ids")
    int updateStatusByIds(@Param("ids") Collection<Long> ids, @Param("status") SeatStatus status);
}
