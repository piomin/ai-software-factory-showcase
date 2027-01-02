package com.example.tickets.event;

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

    List<Seat> findByIdIn(Collection<Long> ids);

    long countByEventId(Long eventId);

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

    boolean existsByEventId(Long eventId);

    long countByEventIdAndHoldReference(Long eventId, String holdReference);

    /**
     * Holds every requested seat of the event that is still FREE in one statement and returns how
     * many rows it changed. The caller compares that count with the requested amount, so a seat
     * taken by someone else in the meantime makes the whole hold roll back instead of being
     * silently skipped.
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE Seat s
            SET s.status = SeatStatus.HELD, s.holdReference = :holdReference
            WHERE s.eventId = :eventId AND s.id IN :seatIds AND s.status = SeatStatus.FREE
            """)
    int holdFreeSeats(Long eventId, Collection<Long> seatIds, String holdReference);

    /**
     * Frees every seat of a hold that is still held or already sold, dropping the hold reference.
     * Selling keeps the hold reference on the seat, so cancelling a paid booking releases those SOLD
     * seats back to FREE and makes them resellable. Every matching row loses its reference, so a
     * repeated release matches nothing and changes zero rows - the release is idempotent. Seats of a
     * different or absent hold reference are never touched, so another customer's sold seat is safe.
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE Seat s
            SET s.status = SeatStatus.FREE, s.holdReference = NULL
            WHERE s.eventId = :eventId AND s.holdReference = :holdReference
              AND s.status IN (SeatStatus.HELD, SeatStatus.SOLD)
            """)
    int releaseSeatsOfHold(Long eventId, String holdReference);

    /**
     * Frees every seat of an event that is still HELD, dropping its hold reference, in one statement.
     * Called when the event is cancelled so that no active hold survives a cancellation: a hold created
     * moments before the event went {@code CANCELLED} - including one racing the cancellation - has its
     * seats released here and its reference cleared, so nothing is left waiting to be sold. Seats already
     * SOLD are deliberately untouched: those belong to completed bookings the refund sweep releases
     * through {@link #releaseSeatsOfHold}, so this method never frees a paid seat or double-counts it.
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE Seat s
            SET s.status = SeatStatus.FREE, s.holdReference = NULL
            WHERE s.eventId = :eventId AND s.status = SeatStatus.HELD
            """)
    int releaseHeldSeatsOfEvent(@Param("eventId") Long eventId);

    /**
     * Turns up to {@code tickets} FREE seats of the event without a hold reference into HELD in one
     * statement and returns how many rows it changed - the seat-side mirror of
     * {@link EventRepository#decreaseAvailableTickets}, so the ticket-count reservation path never
     * picks seat ids in one statement and updates them in another (issue #238). The caller compares
     * the returned count with what it asked for and rolls back when the plan cannot seat every ticket
     * it just took from the pool. Seats carrying a hold reference are skipped: they belong to a seat
     * hold of {@link #holdFreeSeats} and its own release, and taking them would count the same seat
     * on both paths.
     */
    @Modifying
    @Transactional
    @Query(value = """
            UPDATE seats SET status = 'HELD'
            WHERE event_id = :eventId AND status = 'FREE' AND hold_reference IS NULL
              AND id IN (SELECT picked.id FROM (SELECT s.id FROM seats s
                         WHERE s.event_id = :eventId AND s.status = 'FREE' AND s.hold_reference IS NULL
                         ORDER BY s.id FETCH FIRST :tickets ROWS ONLY) picked)
            """, nativeQuery = true)
    int claimFreeSeatsWithoutHold(@Param("eventId") Long eventId, @Param("tickets") int tickets);

    /**
     * Frees up to {@code tickets} HELD seats that carry no hold reference in one statement and returns
     * how many rows it changed. The ticket-count release gives back exactly that many tickets, so a
     * repeated release matches no seat any more, frees nothing and restores nothing - the pool can
     * never be inflated by releasing the same tickets twice (issue #238). A seat of a seat hold keeps
     * its reference and is released through {@link #releaseSeatsOfHold} instead, which pays back the
     * counters of that hold itself.
     */
    @Modifying
    @Transactional
    @Query(value = """
            UPDATE seats SET status = 'FREE'
            WHERE event_id = :eventId AND status = 'HELD' AND hold_reference IS NULL
              AND id IN (SELECT picked.id FROM (SELECT s.id FROM seats s
                         WHERE s.event_id = :eventId AND s.status = 'HELD' AND s.hold_reference IS NULL
                         ORDER BY s.id FETCH FIRST :tickets ROWS ONLY) picked)
            """, nativeQuery = true)
    int releaseHeldSeatsWithoutHold(@Param("eventId") Long eventId, @Param("tickets") int tickets);

    /**
     * Sells the still HELD seats of a hold; the row count lets the caller detect a hold whose
     * seats are not all HELD anymore and roll back instead of selling half of them.
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE Seat s
            SET s.status = SeatStatus.SOLD
            WHERE s.eventId = :eventId AND s.holdReference = :holdReference AND s.status = SeatStatus.HELD
            """)
    int sellHeldSeatsOfHold(Long eventId, String holdReference);

    /**
     * The requested seats this hold did not get: everything the bulk update left alone still
     * carries a different hold reference (or none), and those are the seats that blocked the
     * request. Read through a projection, so the statuses come from the database and not from
     * entities loaded before the bulk update bypassed the persistence context.
     */
    @Query("""
            SELECT NEW com.example.tickets.event.UnavailableSeat(s.id, sec.name, s.rowLabel, s.number, s.status)
            FROM Seat s JOIN s.sector sec
            WHERE s.eventId = :eventId AND s.id IN :seatIds
              AND (s.holdReference IS NULL OR s.holdReference <> :holdReference)
            ORDER BY s.id
            """)
    List<UnavailableSeat> findSeatsMissedByHold(Long eventId, Collection<Long> seatIds, String holdReference);

    /**
     * The seats just held by {@code holdReference}, used to build the hold response with the price
     * of each seat coming from its sector.
     */
    @Query("""
            SELECT NEW com.example.tickets.event.SeatHoldSeatResponse(s.id, sec.name, s.rowLabel, s.number, sec.price, s.status)
            FROM Seat s JOIN s.sector sec
            WHERE s.eventId = :eventId AND s.id IN :seatIds AND s.holdReference = :holdReference AND s.status = SeatStatus.HELD
            ORDER BY s.id
            """)
    List<SeatHoldSeatResponse> findHeldSeatsOfHold(Long eventId, Collection<Long> seatIds, String holdReference);

    /**
     * Removes every seat of an event in one statement and returns how many rows it deleted.
     * Deleting a draft starts here, because {@code fk_seats_event} and {@code fk_seats_sector}
     * both reject removing the event or its sectors while a seat row still points at them
     * (issue #228).
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM Seat s WHERE s.eventId = :eventId")
    int deleteAllByEventId(@Param("eventId") Long eventId);

    /**
     * Removes up to {@code seats} FREE seats of the event in one statement and returns how many rows it
     * deleted - the seat-side counterpart of an organizer lowering the capacity of an event (issue #247).
     * Only FREE seats are ever removed and the newest ones first, so a seat a customer holds or already
     * bought keeps its row, and the caller has to make sure beforehand that the seats it wants to drop
     * are free. The inner selection with {@code FETCH FIRST} mirrors {@link #claimFreeSeatsWithoutHold} so
     * the statement stays portable over H2 and Postgres, which both reject {@code DELETE ... LIMIT}.
     */
    @Modifying
    @Transactional
    @Query(value = """
            DELETE FROM seats
            WHERE event_id = :eventId AND status = 'FREE'
              AND id IN (SELECT picked.id FROM (SELECT s.id FROM seats s
                         WHERE s.event_id = :eventId AND s.status = 'FREE'
                         ORDER BY s.id DESC FETCH FIRST :seats ROWS ONLY) picked)
            """, nativeQuery = true)
    int deleteFreeSeatsOfEvent(@Param("eventId") Long eventId, @Param("seats") int seats);
}
