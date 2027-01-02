-- Tickets issued for paid reservations (#220, req 2). One row per ticket of a booking; the
-- unguessable code is the only outward identifier (req 2.2), so it is unique. seat_label stays
-- NULL for count-based reservations (assumption 5), and the check-in columns stay NULL until an
-- organizer scans the ticket (status flow VALID -> USED/VOID, req 2.3).
CREATE TABLE tickets (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    booking_id BIGINT NOT NULL,
    event_id BIGINT NOT NULL,
    seat_label VARCHAR(255),
    status VARCHAR(20) NOT NULL,
    issued_at TIMESTAMP NOT NULL,
    checked_in_at TIMESTAMP,
    checked_in_by BIGINT,
    guest_name VARCHAR(255) NOT NULL,
    CONSTRAINT uk_tickets_code UNIQUE (code)
);

-- Customer ticket list starts from the booking, organizer lists and check-in lookups from the event.
CREATE INDEX ix_tickets_booking_id ON tickets (booking_id);
CREATE INDEX ix_tickets_event_id ON tickets (event_id);
