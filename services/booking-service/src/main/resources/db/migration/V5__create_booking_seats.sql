-- Seats of a seat-based reservation (#150, req 4.4/4.5): one row per seat the customer picked,
-- keeping sector/row/number/price as they were at booking time plus the event-service hold
-- reference needed to sell or release exactly those seats later. A legacy quantity booking
-- (assumption 5) has no rows here at all.
CREATE TABLE booking_seats (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    booking_id BIGINT NOT NULL,
    seat_id BIGINT NOT NULL,
    sector_name VARCHAR(255),
    row_label VARCHAR(255),
    number INT,
    price DECIMAL(10, 2),
    hold_reference VARCHAR(64) NOT NULL
);

-- Every read of the booked seats starts from the booking.
CREATE INDEX ix_booking_seats_booking_id ON booking_seats (booking_id);
