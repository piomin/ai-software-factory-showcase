package com.example.tickets.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Non-functional requirement N3: the whole plan (up to 2000 seats) must arrive in a single
 * response. Uses real Flyway/H2 repositories and a bulk-seeded plan instead of mocks.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=none")
@Transactional
class SeatMapLargePlanTest {

    private static final int SEAT_COUNT = 2000;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SectorRepository sectorRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private Long eventId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();

        Event event = eventRepository.saveAndFlush(
                new Event(null, "Marathon Fest", "Arena", LocalDate.of(2026, 5, 1), SEAT_COUNT, new BigDecimal("40.00")));
        // The public seat map only serves published events (issue #215), so the plan is published here.
        event.setStatus(EventStatus.PUBLISHED);
        eventRepository.flush();
        eventId = event.getId();
        Sector sector = sectorRepository.saveAndFlush(new Sector(eventId, "Standard", new BigDecimal("40.00")));

        List<Object[]> batch = new ArrayList<>(SEAT_COUNT);
        for (int n = 1; n <= SEAT_COUNT; n++) {
            String status = switch (n % 3) {
                case 0 -> "HELD";
                case 1 -> "SOLD";
                default -> "FREE";
            };
            batch.add(new Object[]{eventId, sector.getId(), "ROW" + ((n - 1) / 10), n, status});
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO seats (event_id, sector_id, row_label, number, status) VALUES (?, ?, ?, ?, ?)", batch);
    }

    @Test
    void getSeatMap_returnsEverySeatOfALargePlanInOneResponse() throws Exception {
        String body = mockMvc.perform(get("/api/events/{id}/seats", eventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(eventId))
                .andExpect(jsonPath("$.sectors.length()").value(1))
                .andExpect(jsonPath("$.seats.length()").value(SEAT_COUNT))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("\"status\":\"FREE\"")
                .contains("\"status\":\"HELD\"")
                .contains("\"status\":\"SOLD\"");
    }
}
