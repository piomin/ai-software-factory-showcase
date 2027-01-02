package com.example.tickets.event;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Issue #238 on a real H2 schema: seat holds (issue #131) and quantity reservations (issue #115) sell out
 * of one pool, and neither of them may count a seat or a ticket twice. Every step of a mixed sequence is
 * checked against the raw {@code events} and {@code seats} rows, so what is asserted is the invariant
 * itself - {@code soldTickets + availableTickets == capacity} and one free seat per available ticket -
 * rather than what an endpoint answered. The fixtures commit for real (no test-managed rollback), which is
 * the only way a rolled-back reservation can be told apart from a half-applied one.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties =
        "spring.datasource.url=jdbc:h2:mem:mixedpool;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000")
class MixedHoldAndCountReservationTest {

    private static final long OWNER = 900238L;
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";
    private static final int CAPACITY = 10;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SectorRepository sectorRepository;

    @Autowired
    private SeatRepository seatRepository;

    @MockitoBean
    private EventCancellationClient bookingClient;

    private final List<Long> createdEventIds = new ArrayList<>();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @AfterEach
    void removeFixtures() {
        createdEventIds.forEach(id -> {
            jdbcTemplate.update("DELETE FROM seat_holds WHERE event_id = ?", id);
            jdbcTemplate.update("DELETE FROM seats WHERE event_id = ?", id);
            jdbcTemplate.update("DELETE FROM sectors WHERE event_id = ?", id);
            jdbcTemplate.update("DELETE FROM events WHERE id = ?", id);
        });
        createdEventIds.clear();
    }

    @Test
    void holdingAndReservingByCountAndReleasingBothKeepsTheTicketInvariant() throws Exception {
        long eventId = seatedEvent("Mixed Fest", CAPACITY, CAPACITY, 0);
        assertPool(eventId, CAPACITY, 0);

        String holdId = holdSeats(eventId, seatIds(eventId, 2));
        assertPool(eventId, 8, 2);

        reserveByCount(eventId, 3).andExpect(status().isCreated());
        assertPool(eventId, 5, 5);
        assertThat(countSeats(eventId, SeatStatus.HELD))
                .as("two seats of the hold and three of the count reservation are taken").isEqualTo(5);

        releaseHold(eventId, holdId);
        assertPool(eventId, 7, 3);

        releaseByCount(eventId, 3).andExpect(status().isNoContent());
        assertPool(eventId, CAPACITY, 0);
        assertThat(countSeats(eventId, SeatStatus.FREE)).isEqualTo(CAPACITY);
    }

    @Test
    void reservingByCountBeyondTheSharedPoolChangesNeitherCountersNorSeats() throws Exception {
        long eventId = seatedEvent("Sold Out Fest", CAPACITY, CAPACITY, 0);
        reserveByCount(eventId, 4).andExpect(status().isCreated());
        // the hold takes the six seats the count reservation left free, so the pool really does run out
        String holdId = holdSeats(eventId, seatIds(eventId, CAPACITY).subList(4, CAPACITY));
        assertPool(eventId, 0, CAPACITY);

        reserveByCount(eventId, 1).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Not enough tickets")));

        assertPool(eventId, 0, CAPACITY);
        assertThat(countSeats(eventId, SeatStatus.SOLD)).isZero();
        assertThat(countSeats(eventId, SeatStatus.HELD)).isEqualTo(CAPACITY);
        releaseHold(eventId, holdId);
        assertPool(eventId, 6, 4);
    }

    @Test
    void holdingMoreSeatsThanTheSharedPoolHasLeftChangesNeitherCountersNorSeats() throws Exception {
        long eventId = seatedEvent("Almost Full Fest", CAPACITY, CAPACITY, 0);
        reserveByCount(eventId, 9).andExpect(status().isCreated());
        assertPool(eventId, 1, 9);
        List<Long> requested = seatIds(eventId, 10).subList(8, 10);

        mockMvc.perform(post("/internal/events/" + eventId + "/seat-hold")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(seatIdsBody(requested)))
                .andExpect(status().isConflict());

        assertPool(eventId, 1, 9);
        assertThat(countSeats(eventId, SeatStatus.FREE)).isEqualTo(1);
        assertThat(countSeats(eventId, SeatStatus.HELD)).isEqualTo(9);
    }

    @Test
    void releasingTheSameTicketsTwiceCannotInflateTheSharedPool() throws Exception {
        long eventId = seatedEvent("Release Twice Fest", CAPACITY, CAPACITY, 0);
        reserveByCount(eventId, 3).andExpect(status().isCreated());
        assertPool(eventId, 7, 3);

        releaseByCount(eventId, 3).andExpect(status().isNoContent());
        assertPool(eventId, CAPACITY, 0);

        releaseByCount(eventId, 3).andExpect(status().isNoContent());
        assertThat(availableTickets(eventId)).as("the second release found no seat to free").isEqualTo(CAPACITY);
        assertThat(soldTickets(eventId)).isZero();
        assertThat(countSeats(eventId, SeatStatus.FREE)).isEqualTo(CAPACITY);
    }

    @Test
    void reservingMoreTicketsThanThePlanHasSeatsChangesNothingEvenWhenTheCountersAllowIt() throws Exception {
        // a pool that drifted above what the plan can seat - exactly what the guard has to catch
        long eventId = seatedEvent("Drifted Fest", 3, 10, 0);

        reserveByCount(eventId, 5).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Not enough tickets")));

        assertCounters(eventId, 10, 0);
        assertThat(countSeats(eventId, SeatStatus.HELD))
                .as("no seat of the plan was taken by the refused reservation").isZero();
        assertThat(countSeats(eventId, SeatStatus.FREE)).isEqualTo(3);
    }

    @Test
    void cancellingReturnsTheStillHeldSeatsOfBothPathsToThePoolExactlyOnce() throws Exception {
        long eventId = seatedEvent("Cancelled Fest", CAPACITY, CAPACITY, 0);
        String holdId = holdSeats(eventId, seatIds(eventId, 2));
        reserveByCount(eventId, 3).andExpect(status().isCreated());
        assertPool(eventId, 5, 5);
        when(bookingClient.cancelEvent(eventId))
                .thenReturn(new EventCancellationSummary(eventId, 1, 0, 0, 0, true));

        mockMvc.perform(post("/api/events/" + eventId + "/cancel")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Storm warning\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertPool(eventId, CAPACITY, 0);

        releaseHold(eventId, holdId);
        releaseByCount(eventId, 3).andExpect(status().isNoContent());

        assertThat(availableTickets(eventId))
                .as("the sweep frees no seat of its own and therefore credits nothing again").isEqualTo(CAPACITY);
        assertThat(soldTickets(eventId)).isZero();
        assertThat(countSeats(eventId, SeatStatus.FREE)).isEqualTo(CAPACITY);
    }

    private long seatedEvent(String name, int seatCount, int availableTickets, int soldTickets) {
        Event event = new Event();
        event.setName(name);
        event.setVenue("Hall");
        event.setCity("Warsaw");
        event.setPrice(new BigDecimal("10.00"));
        event.setStartsAt(LocalDateTime.now().plusDays(60).withNano(0));
        event.setStatus(EventStatus.PUBLISHED);
        event.setOwnerId(OWNER);
        event.setAvailableTickets(availableTickets);
        event.setSoldTickets(soldTickets);
        event.setCancellationPending(false);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        Sector sector = sectorRepository.saveAndFlush(new Sector(saved.getId(), "Standard", new BigDecimal("10.00")));
        for (int number = 1; number <= seatCount; number++) {
            seatRepository.saveAndFlush(new Seat(saved.getId(), sector, "A", number));
        }
        return saved.getId();
    }

    private List<Long> seatIds(long eventId, int count) {
        return seatRepository.findByEventId(eventId).stream()
                .map(Seat::getId)
                .sorted()
                .limit(count)
                .toList();
    }

    private String seatIdsBody(List<Long> seatIds) {
        return "{\"seats\":[" + seatIds.stream().map(String::valueOf).collect(Collectors.joining(",")) + "]}";
    }

    private String holdSeats(long eventId, List<Long> seatIds) throws Exception {
        MvcResult result = mockMvc.perform(post("/internal/events/" + eventId + "/seat-hold")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(seatIdsBody(seatIds)))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.holdId");
    }

    private ResultActions releaseHold(long eventId, String holdId) throws Exception {
        return mockMvc.perform(post("/internal/events/" + eventId + "/seat-holds/" + holdId + "/release"))
                .andExpect(status().isNoContent());
    }

    private ResultActions reserveByCount(long eventId, int tickets) throws Exception {
        return mockMvc.perform(post("/internal/events/" + eventId + "/reservations")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tickets\": " + tickets + "}"));
    }

    private ResultActions releaseByCount(long eventId, int tickets) throws Exception {
        return mockMvc.perform(post("/internal/events/" + eventId + "/ticket-release")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tickets\": " + tickets + "}"));
    }

    /**
     * The invariant of issue #238 read straight from the database: the counters add up to the capacity and
     * every available ticket still stands behind a FREE seat of the plan.
     */
    private void assertPool(long eventId, int expectedAvailable, int expectedSold) {
        assertCounters(eventId, expectedAvailable, expectedSold);
        assertThat(countSeats(eventId, SeatStatus.FREE))
                .as("one free seat per available ticket of event " + eventId)
                .isEqualTo(expectedAvailable);
    }

    private void assertCounters(long eventId, int expectedAvailable, int expectedSold) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT available_tickets, sold_tickets FROM events WHERE id = ?", eventId);
        assertThat(((Number) row.get("available_tickets")).intValue())
                .as("available_tickets of event " + eventId).isEqualTo(expectedAvailable);
        assertThat(((Number) row.get("sold_tickets")).intValue())
                .as("sold_tickets of event " + eventId).isEqualTo(expectedSold);
        assertThat(expectedAvailable + expectedSold)
                .as("sold plus available equals the capacity of event " + eventId).isEqualTo(CAPACITY);
    }

    private int availableTickets(long eventId) {
        return jdbcTemplate.queryForObject("SELECT available_tickets FROM events WHERE id = ?",
                Integer.class, eventId);
    }

    private int soldTickets(long eventId) {
        return jdbcTemplate.queryForObject("SELECT sold_tickets FROM events WHERE id = ?", Integer.class, eventId);
    }

    private long countSeats(long eventId, SeatStatus status) {
        return seatRepository.countByEventIdAndStatus(eventId, status);
    }
}
