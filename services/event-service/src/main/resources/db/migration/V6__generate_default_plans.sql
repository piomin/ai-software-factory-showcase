-- One default sector per event, priced with the event's own price.
INSERT INTO sectors (event_id, name, price)
SELECT e.id, 'Standard', e.price
FROM events e;

-- Seats numbered 1..available_tickets, ten seats per row. Row labels are A, B, C ...
-- and continue AA, AB ... once single letters run out.
INSERT INTO seats (event_id, sector_id, row_label, number, status)
SELECT s.event_id,
       s.id,
       CASE
           WHEN (g.n - 1) / 10 < 26
               THEN CHR(65 + (g.n - 1) / 10)
           WHEN (g.n - 1) / 10 < 702
               THEN CHR(65 + CAST((((g.n - 1) / 10) - 26) / 26 AS INT)) || CHR(65 + (((g.n - 1) / 10) - 26) % 26)
           ELSE CHR(65 + CAST((((g.n - 1) / 10) - 702) / 676 AS INT))
                   || CHR(65 + CAST((((g.n - 1) / 10) - 702) % 676 / 26 AS INT))
                   || CHR(65 + (((g.n - 1) / 10) - 702) % 26)
           END,
       g.n,
       'FREE'
FROM sectors s
         JOIN events e ON e.id = s.event_id
         CROSS JOIN SYSTEM_RANGE(1, (SELECT COALESCE(MAX(e2.available_tickets), 0) FROM events e2)) g(n)
WHERE g.n <= e.available_tickets;
