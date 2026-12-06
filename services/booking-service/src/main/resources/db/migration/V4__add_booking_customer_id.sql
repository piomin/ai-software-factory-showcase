-- Booking ownership (req 4.1): the id of the account that owns the reservation, set from the
-- X-Customer-Id header the gateway injects. Rows created before this change keep NULL and never
-- appear in any customer's list (req 4.2); no FK to the account database (N3).
ALTER TABLE bookings ADD COLUMN customer_id BIGINT NULL;

CREATE INDEX ix_bookings_customer_id ON bookings (customer_id);
