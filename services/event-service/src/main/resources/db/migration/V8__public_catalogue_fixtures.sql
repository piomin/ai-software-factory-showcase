-- Public showcase data for the browsable catalogue (issue #115). The three demo events get the
-- city and description the public list now exposes, plus a start date-time in the future (still at
-- 19:00, the time V7 backfilled) so they keep being reported as PUBLISHED when read. Three extra
-- rows carry the states the public side must hide or report as finished: a DRAFT, a CANCELLED and a
-- PUBLISHED event that has already started. Relative dates keep those fixtures in the right state
-- no matter when the migrations run. Never edit V1-V7.

UPDATE events
SET city = 'Warsaw',
    description = 'Open-air rock festival on the main stadium grounds, three stages, camping included.',
    date = CAST(DATEADD(DAY, 120, CURRENT_DATE) AS DATE),
    starts_at = DATEADD(HOUR, 19, CAST(DATEADD(DAY, 120, CURRENT_DATE) AS TIMESTAMP))
WHERE name = 'Rock Fest 2025';

UPDATE events
SET city = 'Gdansk',
    description = 'Late-night jazz in the harbour club, quartet and big band set.',
    date = CAST(DATEADD(DAY, 140, CURRENT_DATE) AS DATE),
    starts_at = DATEADD(HOUR, 19, CAST(DATEADD(DAY, 140, CURRENT_DATE) AS TIMESTAMP))
WHERE name = 'Jazz Evening';

UPDATE events
SET city = 'Wroclaw',
    description = 'Symphonic season opener with the city philharmonic in the concert hall.',
    date = CAST(DATEADD(DAY, 160, CURRENT_DATE) AS DATE),
    starts_at = DATEADD(HOUR, 19, CAST(DATEADD(DAY, 160, CURRENT_DATE) AS TIMESTAMP))
WHERE name = 'Classical Symphony';

-- Draft: not announced, invisible on the public side and never reservable.
INSERT INTO events (name, venue, date, available_tickets, city, description, status, starts_at)
VALUES ('Studio Sessions', 'Basement Studio', CAST(DATEADD(DAY, 60, CURRENT_DATE) AS DATE), 40, 'Krakow',
        'Recording session with the chamber orchestra, tickets not on sale yet.', 'DRAFT',
        DATEADD(HOUR, 19, CAST(DATEADD(DAY, 60, CURRENT_DATE) AS TIMESTAMP)));

-- Cancelled: hidden from the list, reservable never, but refunds still release its tickets.
INSERT INTO events (name, venue, date, available_tickets, city, description, status, starts_at, cancel_reason)
VALUES ('Opera Gala', 'Grand Theatre', CAST(DATEADD(DAY, 90, CURRENT_DATE) AS DATE), 120, 'Poznan',
        'Verdi programme with the national opera ensemble.', 'CANCELLED',
        DATEADD(HOUR, 19, CAST(DATEADD(DAY, 90, CURRENT_DATE) AS TIMESTAMP)), 'Lead cast withdrawn');

-- Started a month ago: still stored as PUBLISHED, reported as FINISHED on read and not reservable.
INSERT INTO events (name, venue, date, available_tickets, city, description, status, starts_at)
VALUES ('Harbour Lights', 'Old Port Piers', CAST(DATEADD(DAY, -30, CURRENT_DATE) AS DATE), 60, 'Szczecin',
        'Light and drone show over the harbour, already played.', 'PUBLISHED',
        DATEADD(HOUR, 19, CAST(DATEADD(DAY, -30, CURRENT_DATE) AS TIMESTAMP)));
