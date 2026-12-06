package com.example.tickets.booking;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface BookingSeatRepository extends JpaRepository<BookingSeat, Long> {

    /**
     * The booked seats of one booking, in insertion order, i.e. the order the seats were held in
     * (req 4.5). A legacy quantity booking simply has no rows and yields an empty list.
     */
    List<BookingSeat> findByBookingIdOrderByIdAsc(long bookingId);

    /**
     * Same rows for several bookings at once, so listing bookings does not query per row.
     */
    List<BookingSeat> findByBookingIdInOrderByIdAsc(Collection<Long> bookingIds);
}
