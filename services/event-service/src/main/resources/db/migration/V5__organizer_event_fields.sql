-- Adds organizer-managed fields to events (owner, city, description, status,
-- cancellation and a full start date-time). Never edit V1-V4.

ALTER TABLE events ADD COLUMN owner_id BIGINT NULL;
ALTER TABLE events ADD COLUMN city VARCHAR(120) NOT NULL DEFAULT '';
ALTER TABLE events ADD COLUMN description VARCHAR(4000) NOT NULL DEFAULT '';
ALTER TABLE events ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'DRAFT';
ALTER TABLE events ADD COLUMN cancel_reason VARCHAR(500) NULL;
ALTER TABLE events ADD COLUMN cancellation_pending BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE events ADD COLUMN starts_at TIMESTAMP NULL;

-- Backfill the start date-time from the legacy date column at 19:00 Europe/Warsaw
-- (stored as a wall-clock LocalDateTime, so 19:00 local time).
UPDATE events SET starts_at = DATEADD(HOUR, 19, CAST(date AS TIMESTAMP));

-- Rows that existed before this migration are the seeded events from V2 and are
-- already live, so publish them. owner_id is intentionally left NULL.
UPDATE events SET status = 'PUBLISHED';

CREATE INDEX idx_events_owner_id ON events (owner_id);
CREATE INDEX idx_events_status ON events (status);
