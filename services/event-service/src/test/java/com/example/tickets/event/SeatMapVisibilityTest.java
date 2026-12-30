package com.example.tickets.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The public seat map (issue #215, req 1.4) is read through the same public-visibility lookup as the
 * event details, so it is served for a PUBLISHED (or already FINISHED) event only and the plan of a
 * DRAFT or CANCELLED one is answered with the very 404 Problem Detail of an unknown id - never with
 * the sectors and seats behind it. Runs against the real Flyway / H2 schema instead of mocks, because
 * the filtering the test asserts lives in the {@code findPublicById} query; every test rolls back, so
 * the seeded content of the shared database stays untouched.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=none")
@Transactional
class SeatMapVisibilityTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SectorRepository sectorRepository;

    @Autowired
    private SeatRepository seatRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @Test
    void getSeatMap_publishedEvent_returnsThePlan() throws Exception {
        long eventId = eventWithPlan(EventStatus.PUBLISHED, "Public Fest").getId();

        mockMvc.perform(get("/api/events/{id}/seats", eventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(eventId))
                .andExpect(jsonPath("$.sectors.length()").value(1))
                .andExpect(jsonPath("$.sectors[0].name").value("Sector A"))
                .andExpect(jsonPath("$.seats.length()").value(2))
                .andExpect(jsonPath("$.seats[0].status").value("FREE"));
    }

    @Test
    void getSeatMap_draftEvent_returns404ProblemDetail() throws Exception {
        long eventId = eventWithPlan(EventStatus.DRAFT, "Draft Fest").getId();

        mockMvc.perform(get("/api/events/{id}/seats", eventId))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andExpect(jsonPath("$.detail").value("Event not found for id: " + eventId));
    }

    @Test
    void getSeatMap_cancelledEvent_returns404ProblemDetail() throws Exception {
        long eventId = eventWithPlan(EventStatus.CANCELLED, "Cancelled Fest").getId();

        mockMvc.perform(get("/api/events/{id}/seats", eventId))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andExpect(jsonPath("$.detail").value("Event not found for id: " + eventId));
    }

    @Test
    void getSeatMap_finishedEvent_stillReturnsThePlan() throws Exception {
        long eventId = eventWithPlan(EventStatus.FINISHED, "Past Fest").getId();

        mockMvc.perform(get("/api/events/{id}/seats", eventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seats.length()").value(2));
    }

    /** An event in the given status with one sector and two free seats, exactly what the map renders. */
    private Event eventWithPlan(EventStatus status, String name) {
        Event event = eventRepository.saveAndFlush(
                new Event(null, name, "Arena", LocalDate.of(2026, 5, 1), 2, new BigDecimal("40.00")));
        event.setStatus(status);
        eventRepository.flush();

        Sector sector = sectorRepository.saveAndFlush(new Sector(event.getId(), "Sector A", new BigDecimal("40.00")));
        seatRepository.saveAll(List.of(
                new Seat(event.getId(), sector, "A", 1),
                new Seat(event.getId(), sector, "A", 2)));
        seatRepository.flush();
        return event;
    }
}
