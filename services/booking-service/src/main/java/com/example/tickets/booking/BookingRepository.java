package com.example.tickets.booking;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    Optional<Booking> findById(long id);

    /**
     * Bookings in the given status whose payment window ended before the cutoff; used by the
     * expiry job to release reservations whose PENDING_PAYMENT window has passed (req 5.1).
     */
    List<Booking> findByStatusAndExpiresAtBefore(Booking.Status status, LocalDateTime cutoff);

    /**
     * Loads a booking with a pessimistic write lock so concurrent payment submits on the same
     * booking serialize, guaranteeing at most one SUCCESS payment (idempotency, req 3.4).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> findByIdForUpdate(@Param("id") long id);

    /**
     * Every booking of one event, whatever its status; the input of the internal cancellation sweep
     * (req 5.2-5.5). A JPQL-free derived query, so it always reads the database again and also sees
     * bookings committed concurrently.
     */
    List<Booking> findByEventId(long eventId);

    /**
     * Every booking owned by one customer, newest first (req 4.2). Rows written before issue #135
     * have a NULL owner: SQL comparison {@code customer_id = ?} never matches NULL, so a legacy
     * booking never shows up in any customer's list.
     */
    List<Booking> findByCustomerIdOrderByCreatedAtDesc(Long customerId);

    /**
     * Same rows as {@link #findByEventId(long)} but pessimistically locked, the bulk counterpart of
     * {@link #findByIdForUpdate(long)}. Needs an active transaction and is not used by the
     * cancellation sweep, which locks one booking at a time inside its own transaction - locking the
     * whole event first would block those nested transactions.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.eventId = :eventId")
    List<Booking> findByEventIdForUpdate(@Param("eventId") long eventId);

    /**
     * Current status of a single booking, read straight from the database. The cancellation sweep
     * commits every booking in its own transaction and re-checks afterwards, so it must not get a
     * stale persistence-context copy back; a scalar projection always goes to the database and,
     * unlike {@link #findByIdForUpdate(long)}, needs no transaction of its own.
     */
    @Query("select b.status from Booking b where b.id = :id")
    Optional<Booking.Status> findStatusById(@Param("id") long id);
}
