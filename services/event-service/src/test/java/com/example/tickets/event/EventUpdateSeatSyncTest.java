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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Editing the capacity or the price of an event also rewrites its seating plan (issue #247, req 2.3),
 * asserted on the real Flyway / H2 schema through the organizer endpoints: raising the capacity appends
 * free seats to the default sector the event was created with, lowering it removes free seats only -
 * newest first, so a held seat survives - and refuses the edit with a 400 naming {@code capacity} when
 * the seats that are not free would not fit the new capacity any more. A new price lands on the event's
 * sector, which is where every seat of the plan and every hold issued afterwards reads its price from.
 * Every assertion reads the rows behind the endpoints, and every test cleans up after itself so the
 * seeded content of the database stays untouched.
 */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.datasource.url=jdbc:h2:mem:eventupdatesync;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EventUpdateSeatSyncTest {

    private static final long OWNER = 900247L;
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";
    private static final BigDecimal PRICE = new BigDecimal("10.00");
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
            jdbcTemplate.update("DELETE FROM seat_holds WHERE event_id = ?", id);
            jdbcTemplate.update("DELETE FROM seats WHERE event_id = ?", id);
            jdbcTemplate.update("DELETE FROM sectors WHERE event_id = ?", id);
            jdbcTemplate.update("DELETE FROM events WHERE id = ?", id);
        });
        createdEventIds.clear();
    }

    @Test
    void updateDraft_capacityRaisedFromTwentyToThirty_appendsTenFreeSeatsToTheDefaultSector() throws Exception {
        long eventId = createDraft("Sync Fest", 20);
        Sector sectorBefore = sectorRepository.findByEventId(eventId).getFirst();

        mockMvc.perform(update(eventId, body("Raised Fest", PRICE, 30)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capacity").value(30))
                .andExpect(jsonPath("$.availableTickets").value(30))
                .andExpect(jsonPath("$.soldTickets").value(0));

        assertThat(seatCount(eventId)).isEqualTo(30);
        assertThat(freeSeatCount(eventId)).isEqualTo(30);
        List<Seat> seats = seatsOf(eventId);
        assertThat(seats).extracting(Seat::getRowLabel, Seat::getNumber)
                .startsWith(tuple("A", 1))
                .endsWith(tuple("C", 1), tuple("C", 2), tuple("C", 3), tuple("C", 4), tuple("C", 5),
                        tuple("C", 6), tuple("C", 7), tuple("C", 8), tuple("C", 9), tuple("C", 10));
        assertThat(seats).allSatisfy(seat -> {
            assertThat(seat.getStatus()).isEqualTo(SeatStatus.FREE);
            assertThat(seat.getHoldReference()).isNull();
            assertThat(seat.getSectorId()).isEqualTo(sectorBefore.getId());
        });
    }

    @Test
    void updateDraft_capacityLoweredFromThirtyToTwentyFive_keepsTheOlderSeatsAndDropsTheNewestFreeOnes() throws Exception {
        long eventId = createDraft("Shrink Fest", 30);

        mockMvc.perform(update(eventId, body("Shrink Fest", PRICE, 25)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capacity").value(25))
                .andExpect(jsonPath("$.availableTickets").value(25));

        assertThat(seatCount(eventId)).isEqualTo(25);
        assertThat(freeSeatCount(eventId)).isEqualTo(25);
        List<Seat> seats = seatsOf(eventId);
        assertThat(seats).extracting(Seat::getRowLabel, Seat::getNumber).startsWith(tuple("A", 1));
        assertThat(seats).filteredOn(seat -> seat.getRowLabel().equals("C")).hasSize(5)
                .extracting(Seat::getNumber).containsExactlyInAnyOrder(1, 2, 3, 4, 5);
    }

    @Test
    void updateDraft_capacityLoweredBelowTheTakenSeats_returns400AndLeavesPlanAndEventRowAlone() throws Exception {
        long eventId = createDraft("Taken Seats Fest", 8);
        List<Long> takenIds = seatsOf(eventId).stream().map(Seat::getId).limit(6).toList();
        markSeatsTaken(takenIds);

        mockMvc.perform(update(eventId, body("Too Small Fest", PRICE, 5)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.capacity").exists())
                .andExpect(jsonPath("$.detail").value(containsString("6 seats already taken")))
                .andExpect(jsonPath("$.detail").value(containsString("only free seats")));

        assertThat(seatCount(eventId)).isEqualTo(8);
        assertThat(freeSeatCount(eventId)).isEqualTo(2);
        assertThat(takenSeatCount(eventId)).isEqualTo(6);
        Event committed = reload(eventId);
        assertThat(committed.getName()).isEqualTo("Taken Seats Fest");
        assertThat(committed.getAvailableTickets()).isEqualTo(8);
    }

    @Test
    void updateDraft_capacityLoweredAroundHeldSeats_removesOnlyFreeSeatsAndKeepsTheHeldOnes() throws Exception {
        long eventId = createDraft("Held Seats Fest", 12);
        publish(eventId);
        List<Long> heldIds = seatsOf(eventId).stream().map(Seat::getId).limit(2).toList();
        mockMvc.perform(post("/internal/events/" + eventId + "/seat-hold")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(seatIdsBody(heldIds)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.seats.length()").value(2));

        mockMvc.perform(update(eventId, body("Held Seats Fest", PRICE, 10)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capacity").value(10))
                .andExpect(jsonPath("$.availableTickets").value(8))
                .andExpect(jsonPath("$.soldTickets").value(2));

        assertThat(seatCount(eventId)).isEqualTo(10);
        assertThat(freeSeatCount(eventId)).isEqualTo(8);
        assertThat(heldSeatIds(eventId)).containsExactlyElementsOf(heldIds);
        Event committed = reload(eventId);
        assertThat(committed.getSoldTickets()).isEqualTo(2);
        assertThat(committed.getAvailableTickets()).isEqualTo(8);
    }

    @Test
    void updateDraft_priceChangeRewritesTheSectorPriceSoEverySeatAndLaterHoldCostTheNewPrice() throws Exception {
        long eventId = createDraft("Repriced Fest", 5);

        mockMvc.perform(update(eventId, body("Repriced Fest", new BigDecimal("99.00"), 5)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capacity").value(5));

        assertThat(sectorPrice(eventId)).isEqualByComparingTo(new BigDecimal("99.00"));
        assertThat(seatCount(eventId)).isEqualTo(5);

        publish(eventId);
        mockMvc.perform(get("/api/events/" + eventId + "/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sectors.length()").value(1))
                .andExpect(jsonPath("$.sectors[0].price").value(99.00))
                .andExpect(jsonPath("$.seats.length()").value(5))
                .andExpect(jsonPath("$.seats[?(@.price != 99.00)]").isEmpty());

        long seatId = seatsOf(eventId).getFirst().getId();
        mockMvc.perform(post("/internal/events/" + eventId + "/seat-hold")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(seatIdsBody(List.of(seatId))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.seats[0].price").value(99.00))
                .andExpect(jsonPath("$.totalAmount").value(99.00));
    }

    @Test
    void updateEvent_eventWithoutASeatingPlan_staysOnItsTicketCountersAlone() throws Exception {
        long eventId = ownedEventWithoutPlan("Legacy Fest", 50);

        mockMvc.perform(update(eventId, body("Legacy Fest", new BigDecimal("42.50"), 300)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capacity").value(300))
                .andExpect(jsonPath("$.availableTickets").value(300));

        assertThat(seatCount(eventId)).isZero();
        assertThat(sectorCount(eventId)).isZero();
        assertThat(reload(eventId).getPrice()).isEqualByComparingTo(new BigDecimal("42.50"));
    }

    private Event reload(long id) {
        return eventRepository.findById(id).orElseThrow();
    }

    /** The event's seats in the order the plan wrote them, which is the order of their ids. */
    private List<Seat> seatsOf(long eventId) {
        return seatRepository.findByEventId(eventId).stream()
                .sorted(Comparator.comparing(Seat::getId))
                .toList();
    }

    private long seatCount(long eventId) {
        return count("SELECT COUNT(*) FROM seats WHERE event_id = ?", eventId);
    }

    private long freeSeatCount(long eventId) {
        return count("SELECT COUNT(*) FROM seats WHERE event_id = ? AND status = 'FREE'", eventId);
    }

    private long takenSeatCount(long eventId) {
        return count("SELECT COUNT(*) FROM seats WHERE event_id = ? AND status <> 'FREE'", eventId);
    }

    private long sectorCount(long eventId) {
        return count("SELECT COUNT(*) FROM sectors WHERE event_id = ?", eventId);
    }

    private List<Long> heldSeatIds(long eventId) {
        return jdbcTemplate.queryForList(
                "SELECT id FROM seats WHERE event_id = ? AND status = 'HELD' ORDER BY id", Long.class, eventId);
    }

    private BigDecimal sectorPrice(long eventId) {
        return jdbcTemplate.queryForObject("SELECT price FROM sectors WHERE event_id = ?", BigDecimal.class, eventId);
    }

    private long count(String sql, long eventId) {
        Long counted = jdbcTemplate.queryForObject(sql, Long.class, eventId);
        return counted == null ? 0 : counted;
    }

    /**
     * Takes the given seats straight on the table, without touching the ticket counters, so the plan
     * holds seats that the sold-ticket floor of {@code EventService.updateEvent} knows nothing about and
     * the plan-side floor is the rule that refuses the edit.
     */
    private void markSeatsTaken(List<Long> seatIds) {
        String placeholders = seatIds.stream().map(id -> "?").collect(Collectors.joining(","));
        jdbcTemplate.update("UPDATE seats SET status = 'SOLD' WHERE id IN (" + placeholders + ")",
                seatIds.toArray());
    }

    private long createDraft(String name, int capacity) throws Exception {
        String location = mockMvc.perform(post("/api/events")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(name, PRICE, capacity)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.capacity").value(capacity))
                .andReturn().getResponse().getHeader("Location");
        assertThat(location).isNotNull();
        long id = Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
        createdEventIds.add(id);
        return id;
    }

    /** An event written without any sector or seat row, the way seeded fixtures look. */
    private long ownedEventWithoutPlan(String name, int availableTickets) {
        Event event = new Event();
        event.setName(name);
        event.setVenue("Arena");
        event.setCity("Warsaw");
        event.setPrice(PRICE);
        event.setStartsAt(FUTURE_START);
        event.setStatus(EventStatus.DRAFT);
        event.setOwnerId(OWNER);
        event.setAvailableTickets(availableTickets);
        event.setSoldTickets(0);
        event.setCancellationPending(false);
        long id = eventRepository.saveAndFlush(event).getId();
        createdEventIds.add(id);
        return id;
    }

    private void publish(long eventId) throws Exception {
        mockMvc.perform(post("/api/events/" + eventId + "/publish")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    private MockHttpServletRequestBuilder update(long id, String body) {
        return put("/api/events/" + id + "/management")
                .header(USER_ID_HEADER, String.valueOf(OWNER))
                .header(USER_ROLE_HEADER, ORGANIZER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON);
    }

    private static String seatIdsBody(List<Long> seatIds) {
        return "{\"seats\":[" + seatIds.stream().map(String::valueOf).collect(Collectors.joining(",")) + "]}";
    }

    private static String body(String name, BigDecimal price, int capacity) {
        return """
                {
                    "name": "%s",
                    "description": "Edited by its organizer",
                    "venue": "Arena",
                    "city": "Warsaw",
                    "startsAt": "%s",
                    "price": %s,
                    "capacity": %d
                }
                """.formatted(name, FUTURE_START, price.toPlainString(), capacity);
    }
}
