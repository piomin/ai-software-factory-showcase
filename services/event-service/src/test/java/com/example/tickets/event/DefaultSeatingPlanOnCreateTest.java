package com.example.tickets.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The default seating plan written when an organizer creates an event (issue #175, req 1.1/1.3) on the
 * real H2 / Flyway schema: every fresh event owns exactly one sector priced like the event and exactly
 * {@code capacity} free seats laid out in rows of ten with the row labels of the
 * {@code V6__generate_default_plans.sql} migration, so its seat map renders seats as soon as the event is published
 * (the public map answers 404 while the event is still a draft, issue #215) and its
 * availability is counted from those seat rows instead of the legacy {@code availableTickets} counter.
 * A creation rejected by validation leaves neither an event nor a sector nor a seat behind, because the
 * plan is written in the very transaction that inserts the event row. Every test runs in a rolled-back
 * transaction, so the shared in-memory database keeps its seeded content.
 */
@SpringBootTest
@Transactional
class DefaultSeatingPlanOnCreateTest {

    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";
    private static final long ORGANIZER_ID = 900175L;
    private static final LocalDateTime FUTURE_START = LocalDateTime.now().plusDays(60).withNano(0);

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SectorRepository sectorRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private EventAvailabilityService availabilityService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @Test
    void createDraft_capacityTwelve_writesOnePricedSectorWithTwelveFreeSeatsInTwoRows() throws Exception {
        long eventId = createEvent("Seated Fest", new BigDecimal("50.00"), 12);

        assertThat(sectorRepository.findByEventId(eventId)).singleElement()
                .satisfies(sector -> {
                    assertThat(sector.getEventId()).isEqualTo(eventId);
                    assertThat(sector.getName()).isEqualTo("Sector A");
                    assertThat(sector.getPrice()).isEqualByComparingTo(new BigDecimal("50.00"));
                });
        Sector sector = sectorRepository.findByEventId(eventId).getFirst();

        List<Seat> seats = seatsOf(eventId);
        assertThat(seats).hasSize(12);
        assertThat(seats).allSatisfy(seat -> {
            assertThat(seat.getStatus()).isEqualTo(SeatStatus.FREE);
            assertThat(seat.getHoldReference()).isNull();
            assertThat(seat.getSectorId()).isEqualTo(sector.getId());
            assertThat(seat.getSectorName()).isEqualTo("Sector A");
        });
        assertThat(seats).extracting(Seat::getRowLabel, Seat::getNumber).containsExactly(
                tuple("A", 1), tuple("A", 2), tuple("A", 3), tuple("A", 4), tuple("A", 5),
                tuple("A", 6), tuple("A", 7), tuple("A", 8), tuple("A", 9), tuple("A", 10),
                tuple("B", 1), tuple("B", 2));
        assertThat(seatRepository.countByEventIdAndStatus(eventId, SeatStatus.FREE)).isEqualTo(12);

        publish(eventId);
        mockMvc.perform(get("/api/events/" + eventId + "/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(eventId))
                .andExpect(jsonPath("$.sectors.length()").value(1))
                .andExpect(jsonPath("$.sectors[0].name").value("Sector A"))
                .andExpect(jsonPath("$.sectors[0].price").value(50.00))
                .andExpect(jsonPath("$.seats.length()").value(12))
                .andExpect(jsonPath("$.seats[*].row").value(hasItems("A", "B")))
                .andExpect(jsonPath("$.seats[*].sectorName").value(hasItems("Sector A")))
                .andExpect(jsonPath("$.seats[?(@.status != 'FREE')]").isEmpty())
                .andExpect(jsonPath("$.seats[?(@.price != 50.00)]").isEmpty());
    }

    @Test
    void createDraft_capacityTwelve_countsAvailabilityFromTheSeatRowsAndNotFromTheStoredCounter() throws Exception {
        long eventId = createEvent("Counted Fest", new BigDecimal("20.00"), 12);
        Event event = eventRepository.findById(eventId).orElseThrow();

        assertThat(availabilityService.availableTickets(event)).isEqualTo(12);

        // A stored counter that no longer matches the plan proves the number comes from the seats.
        event.setAvailableTickets(3);
        eventRepository.flush();

        assertThat(availabilityService.availableTickets(event)).isEqualTo(12);
    }

    @Test
    void createDraft_capacityOne_writesExactlyOneFreeSeatInOneRow() throws Exception {
        long eventId = createEvent("One Seat Fest", new BigDecimal("9.99"), 1);

        assertThat(sectorRepository.findByEventId(eventId)).singleElement()
                .satisfies(sector -> assertThat(sector.getPrice()).isEqualByComparingTo(new BigDecimal("9.99")));
        assertThat(seatsOf(eventId)).singleElement()
                .satisfies(seat -> {
                    assertThat(seat.getRowLabel()).isEqualTo("A");
                    assertThat(seat.getNumber()).isEqualTo(1);
                    assertThat(seat.getStatus()).isEqualTo(SeatStatus.FREE);
                });
        assertThat(availabilityService.availableTickets(eventRepository.findById(eventId).orElseThrow()))
                .isEqualTo(1);

        publish(eventId);
        mockMvc.perform(get("/api/events/" + eventId + "/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seats.length()").value(1))
                .andExpect(jsonPath("$.seats[0].row").value("A"))
                .andExpect(jsonPath("$.seats[0].number").value(1))
                .andExpect(jsonPath("$.seats[0].status").value("FREE"))
                .andExpect(jsonPath("$.seats[0].price").value(9.99));
    }

    @Test
    void createDraft_startInThePast_returns400AndWritesNoEventNoSectorNoSeat() throws Exception {
        long eventsBefore = eventRepository.count();
        long sectorsBefore = sectorRepository.count();
        long seatsBefore = seatRepository.count();

        mockMvc.perform(post("/api/events")
                        .header(USER_ID_HEADER, ORGANIZER_ID)
                        .header(USER_ROLE_HEADER, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Past Fest", new BigDecimal("50.00"), 12,
                                LocalDateTime.now().minusDays(5).withNano(0))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors.startsAt").exists())
                .andExpect(jsonPath("$.detail").value(containsString("startsAt")));

        assertThat(eventRepository.count()).isEqualTo(eventsBefore);
        assertThat(sectorRepository.count()).isEqualTo(sectorsBefore);
        assertThat(seatRepository.count()).isEqualTo(seatsBefore);
    }

    /** Publishes the organizer's own draft so its seat map becomes part of the public API (issue #215). */
    private void publish(long eventId) throws Exception {
        mockMvc.perform(post("/api/events/" + eventId + "/publish")
                        .header(USER_ID_HEADER, ORGANIZER_ID)
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    /** The event's seats ordered by id, which is the order the default plan writes them in. */
    private List<Seat> seatsOf(long eventId) {
        return seatRepository.findByEventId(eventId).stream()
                .sorted(Comparator.comparing(Seat::getId))
                .toList();
    }

    /** Creates a draft through {@code POST /api/events} and returns the id from its Location header. */
    private long createEvent(String name, BigDecimal price, int capacity) throws Exception {
        String location = mockMvc.perform(post("/api/events")
                        .header(USER_ID_HEADER, ORGANIZER_ID)
                        .header(USER_ROLE_HEADER, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(name, price, capacity, FUTURE_START)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.capacity").value(capacity))
                .andReturn().getResponse().getHeader("Location");
        assertThat(location).isNotNull();
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private static String body(String name, BigDecimal price, int capacity, LocalDateTime startsAt) {
        return """
                {
                    "name": "%s",
                    "description": "Default plan created with the event",
                    "venue": "Main Stadium",
                    "city": "Warsaw",
                    "startsAt": "%s",
                    "price": %s,
                    "capacity": %d
                }
                """.formatted(name, startsAt, price.toPlainString(), capacity);
    }
}
