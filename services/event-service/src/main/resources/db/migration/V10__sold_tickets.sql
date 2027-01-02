-- Adds the sold ticket counter to events (issue #158). The organizer view derives the event
-- capacity as availableTickets + soldTickets, so both columns must live side by side and move
-- together on every reservation / release (see the atomic updates in EventRepository).
--
-- The requested file name V6__sold_tickets.sql is impossible: V6__generate_default_plans.sql
-- already owns version 6, so V10 is the next free Flyway slot.
--
-- Backfill: where a seating plan makes the capacity known (the number of seat rows), the sold
-- tickets are the seats that are not available - capacity minus available_tickets, never below
-- zero. Events without a seating plan keep 0, so their capacity stays equal to available_tickets.
ALTER TABLE events ADD COLUMN sold_tickets INT NOT NULL DEFAULT 0;

UPDATE events
SET sold_tickets = GREATEST(
        (SELECT COUNT(*) FROM seats s WHERE s.event_id = events.id) - available_tickets, 0)
WHERE EXISTS (SELECT 1 FROM seats s WHERE s.event_id = events.id);
