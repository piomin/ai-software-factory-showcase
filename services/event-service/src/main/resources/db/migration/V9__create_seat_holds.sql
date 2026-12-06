-- One row per seat hold issued by POST /api/events/{eventId}/seat-hold. The hold reference is the
-- identifier booking-service keeps and later calls release/sell with; the seats themselves carry it
-- in seats.hold_reference only while they are still HELD, so the table is what makes an already
-- released hold recognisable (release stays idempotent while an unknown hold answers 404).
CREATE TABLE seat_holds (
    hold_reference VARCHAR(64) NOT NULL PRIMARY KEY,
    event_id BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL,
    CONSTRAINT fk_seat_holds_event FOREIGN KEY (event_id) REFERENCES events (id)
);

CREATE INDEX ix_seat_holds_event_id ON seat_holds (event_id);

-- Release and sell look seats up by (event, hold reference).
CREATE INDEX ix_seats_event_hold_reference ON seats (event_id, hold_reference);
