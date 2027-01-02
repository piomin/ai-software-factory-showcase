package com.example.tickets.event;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Applies the migrations to throwaway in-memory databases so the generated plans can be read
 * straight from the schema. The open connection keeps each H2 database alive across Flyway runs.
 */
class SeatingPlanMigrationTest {

    @Test
    void allMigrationsApplyAndGiveEverySeededEventItsPlan() throws SQLException {
        String url = uniqueUrl("plans");
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            Flyway flyway = Flyway.configure().dataSource(url, "sa", "").load();
            flyway.migrate();

            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));

            assertThat(appliedVersions(flyway)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");

            // V6 generates the default plans for the events that exist when it runs, i.e. the three
            // rows seeded by V2; the public catalogue fixtures added by V8 are not bookable and
            // deliberately come without a plan.
            List<Map<String, Object>> plans = jdbc.queryForList("""
                    SELECT e.name,
                           e.available_tickets,
                           e.price,
                           (SELECT COUNT(*) FROM sectors s WHERE s.event_id = e.id) AS sectors,
                           (SELECT s.name FROM sectors s WHERE s.event_id = e.id) AS sector_name,
                           (SELECT s.price FROM sectors s WHERE s.event_id = e.id) AS sector_price,
                           (SELECT COUNT(*) FROM seats st WHERE st.event_id = e.id AND st.status = 'FREE') AS free_seats,
                           (SELECT COUNT(DISTINCT st.row_label) FROM seats st WHERE st.event_id = e.id) AS rows_used
                    FROM events e
                    WHERE e.name IN ('Rock Fest 2025', 'Jazz Evening', 'Classical Symphony')
                    ORDER BY e.id
                    """);

            assertThat(plans).hasSize(3);
            assertThat(plans).allSatisfy(plan -> {
                int availableTickets = ((Number) plan.get("available_tickets")).intValue();
                assertThat(availableTickets).isGreaterThan(0);
                assertThat(((Number) plan.get("sectors")).longValue()).isEqualTo(1L);
                assertThat(plan.get("sector_name")).isEqualTo("Standard");
                assertThat((BigDecimal) plan.get("sector_price")).isEqualByComparingTo((BigDecimal) plan.get("price"));
                assertThat(((Number) plan.get("free_seats")).longValue()).isEqualTo(availableTickets);
                assertThat(((Number) plan.get("rows_used")).longValue()).isEqualTo((availableTickets + 9) / 10);
            });
            assertThat(plans.stream().map(plan -> ((Number) plan.get("available_tickets")).intValue()).toList())
                    .containsExactly(5000, 200, 800);
        }
    }

    @Test
    void generatedSeatsAreGroupedIntoTenPerRowLabelledFromA() throws SQLException {
        String url = uniqueUrl("rows");
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            Flyway.configure().dataSource(url, "sa", "").load().migrate();

            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));

            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM (
                        SELECT st.row_label FROM seats st
                        JOIN events e ON e.id = st.event_id
                        WHERE e.name = 'Jazz Evening'
                        GROUP BY st.row_label
                        HAVING COUNT(*) <> 10
                    )
                    """, Long.class)).isZero();
            assertThat(jdbc.queryForObject("""
                    SELECT MIN(st.row_label) || '-' || MAX(st.row_label) FROM seats st
                    JOIN events e ON e.id = st.event_id
                    WHERE e.name = 'Jazz Evening'
                    """, String.class)).isEqualTo("A-T");
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM seats st
                    JOIN events e ON e.id = st.event_id
                    WHERE e.name = 'Jazz Evening' AND st.status <> 'FREE'
                    """, Long.class)).isZero();
        }
    }

    @Test
    void eventWithoutTicketsGetsSectorButNoSeats() throws SQLException {
        String url = uniqueUrl("zero-tickets");
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            Flyway.configure().dataSource(url, "sa", "").target("4").load().migrate();
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("""
                        INSERT INTO events (name, venue, date, available_tickets, price)
                        VALUES ('Empty Gig', 'Closed Venue', '2026-01-01', 0, 25.00)
                        """);
            }

            Flyway.configure().dataSource(url, "sa", "").load().migrate();

            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));

            assertThat(jdbc.queryForList("""
                    SELECT e.available_tickets,
                           (SELECT COUNT(*) FROM sectors s WHERE s.event_id = e.id) AS sectors,
                           (SELECT s.name FROM sectors s WHERE s.event_id = e.id) AS sector_name,
                           (SELECT s.price FROM sectors s WHERE s.event_id = e.id) AS sector_price,
                           (SELECT COUNT(*) FROM seats st WHERE st.event_id = e.id) AS seats
                    FROM events e
                    WHERE e.name = 'Empty Gig'
                    """)).singleElement().satisfies(plan -> {
                assertThat(((Number) plan.get("available_tickets")).intValue()).isZero();
                assertThat(((Number) plan.get("sectors")).longValue()).isEqualTo(1L);
                assertThat(plan.get("sector_name")).isEqualTo("Standard");
                assertThat((BigDecimal) plan.get("sector_price")).isEqualByComparingTo("25.00");
                assertThat(((Number) plan.get("seats")).longValue()).isZero();
            });
        }
    }

    /**
     * Guards the workaround for the H2 2.4.240 check-constraint bug described in V5: the constraint
     * must keep rejecting other values although it was created by Flyway's connection and is used
     * from this one.
     */
    @Test
    void statusIsCheckedByTheDatabaseFromAnotherConnection() throws SQLException {
        String url = uniqueUrl("status-check");
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            Flyway.configure().dataSource(url, "sa", "").load().migrate();

            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            Long sectorId = jdbc.queryForObject("SELECT id FROM sectors WHERE event_id = 2", Long.class);

            jdbc.update("INSERT INTO seats (event_id, sector_id, row_label, number, status) VALUES (2, ?, 'CH', 1, 'SOLD')", sectorId);
            assertThat(jdbc.queryForObject("""
                    SELECT status FROM seats WHERE event_id = 2 AND row_label = 'CH' AND number = 1
                    """, String.class)).isEqualTo("SOLD");

            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO seats (event_id, sector_id, row_label, number, status) VALUES (2, ?, 'CH', 2, 'TAKEN')", sectorId))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("CK_SEATS_STATUS");
        }
    }

    private List<String> appliedVersions(Flyway flyway) {
        return Arrays.stream(flyway.info().applied())
                .map(MigrationInfo::getVersion)
                .filter(Objects::nonNull)
                .map(version -> version.getVersion())
                .toList();
    }

    private String uniqueUrl(String name) {
        return "jdbc:h2:mem:seating-plan-" + name + "-" + UUID.randomUUID();
    }
}
