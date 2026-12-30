package com.example.tickets.event;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Deleting a draft that was created through {@code POST /api/events} on the real H2 / Flyway schema
 * (issue #228, req 2.4 / issue #103 req 4.7): such a draft always owns the default seating plan of
 * issue #175, so the delete has to take the seats, then the sector, then the event row out in one
 * transaction, or {@code fk_sectors_event} rejects the removal of the event. The two guards in
 * front of the delete stay intact: a draft that already has tickets taken or a seat hold answers
 * 409 and loses nothing. The teardown is asserted through the repositories, not through the seat
 * map, because since issue #215 the seat map of any DRAFT answers 404 anyway and proves nothing.
 * Runs against its own in-memory database.
 */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.datasource.url=jdbc:h2:mem:draftdeletionplan;DB_CLOSE_DELAY=-1"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DeleteDraftWithSeatingPlanTest {

    private static final long OWNER = 900228L;
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";
    private static final LocalDateTime FUTURE_START = LocalDateTime.now().plusDays(60).withNano(0);
    private static final int CAPACITY = 12;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SectorRepository sectorRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private SeatHoldRepository seatHoldRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private final List<Long> createdEventIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @AfterEach
    void cleanUp() {
        createdEventIds.forEach(id -> {
            // SeatHold implements Persistable as always-new, so repository deletes silently skip it
            jdbcTemplate.update("DELETE FROM seat_holds WHERE event_id = ?", id);
            seatRepository.deleteAllByEventId(id);
            sectorRepository.deleteAllByEventId(id);
            if (eventRepository.existsById(id)) {
                eventRepository.deleteById(id);
            }
        });
        createdEventIds.clear();
    }

    @Test
    void deleteDraft_apiCreatedEmptyDraft_returns204AndRemovesEventSectorAndSeats() throws Exception {
        long id = createDraft("Deletable Seated Fest");
        assertThat(sectorRepository.countByEventId(id)).isEqualTo(1);
        assertThat(seatRepository.findByEventId(id)).hasSize(CAPACITY);

        mockMvc.perform(delete("/api/events/" + id + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isNoContent());

        assertThat(eventRepository.existsById(id)).isFalse();
        assertThat(sectorRepository.findByEventId(id)).isEmpty();
        assertThat(sectorRepository.countByEventId(id)).isZero();
        assertThat(seatRepository.findByEventId(id)).isEmpty();
        assertThat(seatRepository.countByEventIdAndStatus(id, SeatStatus.FREE)).isZero();

        mockMvc.perform(get("/api/events/" + id + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Event Not Found"));
    }

    @Test
    void deleteDraft_apiCreatedDraftWithSoldTickets_returns409AndKeepsEventSectorAndSeats() throws Exception {
        long id = createDraft("Sold Seated Draft");
        markSold(id, 3);

        mockMvc.perform(delete("/api/events/" + id + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Event Has Tickets"))
                .andExpect(jsonPath("$.detail").value(containsString("3 tickets taken")))
                .andExpect(jsonPath("$.detail").value(containsString("cancel")));

        assertThat(eventRepository.existsById(id)).isTrue();
        assertThat(sectorRepository.countByEventId(id)).isEqualTo(1);
        assertThat(seatRepository.findByEventId(id)).hasSize(CAPACITY);
    }

    @Test
    void deleteDraft_apiCreatedDraftWithSeatHold_returns409AndKeepsEventSectorAndSeats() throws Exception {
        long id = createDraft("Held Seated Draft");
        // issue #216 refuses new holds for a DRAFT, so the hold row is seeded straight into the table
        String holdReference = "hold-228-" + id;
        seatHoldRepository.saveAndFlush(new SeatHold(holdReference, id, LocalDateTime.now()));

        mockMvc.perform(delete("/api/events/" + id + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Event Has Tickets"))
                .andExpect(jsonPath("$.detail").value(containsString("open seat hold")))
                .andExpect(jsonPath("$.detail").value(containsString("cancel")));

        assertThat(eventRepository.existsById(id)).isTrue();
        assertThat(sectorRepository.countByEventId(id)).isEqualTo(1);
        assertThat(seatRepository.findByEventId(id)).hasSize(CAPACITY);
        assertThat(seatHoldRepository.existsById(holdReference)).isTrue();
    }

    /** Writes the sold counter of a freshly created draft outside the API, mirroring a paid booking. */
    private void markSold(long id, int sold) {
        Event event = eventRepository.findById(id).orElseThrow();
        event.setSoldTickets(sold);
        event.setAvailableTickets(CAPACITY - sold);
        eventRepository.saveAndFlush(event);
    }

    /** Creates a draft through {@code POST /api/events}, which gives it the default seating plan. */
    private long createDraft(String name) throws Exception {
        String location = mockMvc.perform(post("/api/events")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "name": "%s",
                                    "description": "Draft with the default seating plan",
                                    "venue": "Main Stadium",
                                    "city": "Warsaw",
                                    "startsAt": "%s",
                                    "price": 25.00,
                                    "capacity": %d
                                }
                                """.formatted(name, FUTURE_START, CAPACITY)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn().getResponse().getHeader("Location");
        assertThat(location).isNotNull();
        long id = Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
        createdEventIds.add(id);
        return id;
    }
}
