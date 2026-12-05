CREATE TABLE sectors (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    price DECIMAL(10,2) NOT NULL,
    CONSTRAINT uk_sectors_event_name UNIQUE (event_id, name),
    CONSTRAINT fk_sectors_event FOREIGN KEY (event_id) REFERENCES events (id)
);

CREATE INDEX ix_sectors_event_id ON sectors (event_id);

-- ck_seats_status keeps the status column in step with the SeatStatus enum. H2 2.4.240 rejects
-- every row of a CHECK whose expression compares the column with plain string literals, i.e.
-- status IN ('FREE', 'HELD', 'SOLD'), as soon as the insert runs in a session other than the one
-- that created the constraint - which is always true here, because Flyway runs the DDL and the
-- application writes the rows. POSITION() expresses the same rule in a form H2 evaluates correctly.
CREATE TABLE seats (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id BIGINT NOT NULL,
    sector_id BIGINT NOT NULL,
    row_label VARCHAR(255) NOT NULL,
    number INT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'FREE',
    hold_reference VARCHAR(64),
    CONSTRAINT fk_seats_event FOREIGN KEY (event_id) REFERENCES events (id),
    CONSTRAINT fk_seats_sector FOREIGN KEY (sector_id) REFERENCES sectors (id),
    CONSTRAINT ck_seats_status CHECK (POSITION(CONCAT(',', status, ','), ',FREE,HELD,SOLD,') > 0),
    CONSTRAINT uk_seats_event_sector_row_number UNIQUE (event_id, sector_id, row_label, number)
);

CREATE INDEX ix_seats_event_status ON seats (event_id, status);
CREATE INDEX ix_seats_sector_id ON seats (sector_id);
