package com.example.tickets.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Requirement N1: two callers must never hold the same seat at the same time. The test races real
 * HTTP requests through a real Spring context and H2 connection pool, so the single bulk update of
 * the hold is what actually decides the winner.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties =
        "spring.datasource.url=jdbc:h2:mem:seatholdrace;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
class SeatHoldConcurrencyTest {

    private static final int CALLERS = 5;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private SectorRepository sectorRepository;

    private MockMvc mockMvc;
    private long eventId;
    private long seatId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        eventId = eventRepository.findAll().getFirst().getId();
        seatId = seatRepository.findByEventId(eventId).stream().map(Seat::getId).sorted().findFirst().orElseThrow();
    }

    @Test
    void concurrentHoldOfSameSeat_exactlyOneCallerWinsAndTheRestGet409() throws Exception {
        int[] before = counters(eventId);
        String body = "{\"seats\":[" + seatId + "]}";
        ExecutorService executor = Executors.newFixedThreadPool(CALLERS);
        CountDownLatch ready = new CountDownLatch(CALLERS);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<CallResult>> futures = new ArrayList<>();
            for (int caller = 0; caller < CALLERS; caller++) {
                Callable<CallResult> call = () -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        int status = mockMvc.perform(post("/internal/events/" + eventId + "/seat-hold")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                                .andReturn().getResponse().getStatus();
                        return new CallResult(status, null);
                    } catch (Exception ex) {
                        return new CallResult(-1, ex.toString());
                    }
                };
                futures.add(executor.submit(call));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("all callers reached the barrier").isTrue();
            start.countDown();

            List<CallResult> results = new ArrayList<>();
            for (Future<CallResult> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }

            assertThat(results).extracting(CallResult::error).allSatisfy(error ->
                    assertThat(error).as("no caller may fail with an unexpected error").isNull());
            assertThat(results.stream().filter(result -> result.status() == 201).count())
                    .as("exactly one hold succeeds: %s", results)
                    .isEqualTo(1);
            assertThat(results.stream().filter(result -> result.status() == 409).count())
                    .as("every other caller is told the seat is gone: %s", results)
                    .isEqualTo(CALLERS - 1L);
        } finally {
            executor.shutdownNow();
        }

        assertThat(heldSeatCount(eventId)).as("the seat is held exactly once, no matter how many callers raced")
                .isEqualTo(1);
        assertThat(counters(eventId)).as("the one winning seat moves the counters by exactly one")
                .containsExactly(before[0] - 1, before[1] + 1);
    }

    /**
     * Requirement N1 + N2 on a small plan: several callers race for a two-seat event, three of them
     * for each single seat. Exactly one caller may win a seat, and the ticket counters - moved in the
     * same transaction as the seat (issue #227) - must end up exactly consistent: two seats sold, the
     * pool drained, {@code availableTickets + soldTickets} still equal to the capacity, and no seat
     * held by two holds.
     */
    @Test
    void concurrentHoldsOnSmallPlan_neverDoubleSellAndKeepTheCountersConsistent() throws Exception {
        SmallPlan plan = createPublishedTwoSeatPlan();
        int capacity = plan.seatIds.size();
        try {
            List<String> bodies = new ArrayList<>();
            // three callers per seat: seat 0 gets callers 0,3; seat 1 gets callers 1,4 ... plus spares.
            for (int caller = 0; caller < 6; caller++) {
                long seat = plan.seatIds.get(caller % capacity);
                bodies.add("{\"seats\":[" + seat + "]}");
            }

            List<CallResult> results = raceHolds(plan.eventId, bodies);

            assertThat(results).extracting(CallResult::error).allSatisfy(error ->
                    assertThat(error).as("no caller may fail with an unexpected error").isNull());
            long succeeded = results.stream().filter(result -> result.status() == 201).count();
            long conflicted = results.stream().filter(result -> result.status() == 409).count();
            assertThat(succeeded).as("each seat is won by exactly one caller: %s", results).isEqualTo(capacity);
            assertThat(conflicted).as("every other caller is refused: %s", results).isEqualTo(results.size() - capacity);

            assertThat(heldSeatCount(plan.eventId)).as("no seat is held twice").isEqualTo(capacity);
            assertThat(counters(plan.eventId)).as("sold equals the held seats, the pool is drained, capacity intact")
                    .containsExactly(0, capacity);
        } finally {
            deletePlan(plan);
        }
    }

    private List<CallResult> raceHolds(long eventId, List<String> bodies) throws Exception {
        int callers = bodies.size();
        ExecutorService executor = Executors.newFixedThreadPool(callers);
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<CallResult>> futures = new ArrayList<>();
            for (String body : bodies) {
                Callable<CallResult> call = () -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        int status = mockMvc.perform(post("/internal/events/" + eventId + "/seat-hold")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                                .andReturn().getResponse().getStatus();
                        return new CallResult(status, null);
                    } catch (Exception ex) {
                        return new CallResult(-1, ex.toString());
                    }
                };
                futures.add(executor.submit(call));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("all callers reached the barrier").isTrue();
            start.countDown();
            List<CallResult> results = new ArrayList<>();
            for (Future<CallResult> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    private SmallPlan createPublishedTwoSeatPlan() {
        Event event = new Event();
        event.setName("Small Plan " + System.nanoTime());
        event.setVenue("Small Venue");
        event.setPrice(BigDecimal.valueOf(25));
        event.setStatus(EventStatus.PUBLISHED);
        event.setStartsAt(LocalDateTime.now().plusDays(30));
        event.setOwnerId(900_175L);
        event.setAvailableTickets(2);
        event.setSoldTickets(0);
        event.setCancellationPending(false);
        Event saved = eventRepository.saveAndFlush(event);

        Sector sector = new Sector(saved.getId(), "Sector A", BigDecimal.valueOf(25));
        sectorRepository.save(sector);
        Seat first = new Seat(saved.getId(), sector, "A", 1);
        Seat second = new Seat(saved.getId(), sector, "A", 2);
        seatRepository.saveAll(List.of(first, second));
        return new SmallPlan(saved.getId(), List.of(first.getId(), second.getId()));
    }

    private void deletePlan(SmallPlan plan) {
        jdbcTemplate.update("DELETE FROM seat_holds WHERE event_id = ?", plan.eventId);
        jdbcTemplate.update("DELETE FROM seats WHERE event_id = ?", plan.eventId);
        jdbcTemplate.update("DELETE FROM sectors WHERE event_id = ?", plan.eventId);
        jdbcTemplate.update("DELETE FROM events WHERE id = ?", plan.eventId);
    }

    private long heldSeatCount(long eventId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM seats WHERE event_id = ? AND status = 'HELD'", Long.class, eventId);
        return count == null ? 0 : count;
    }

    private int[] counters(long eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT available_tickets, sold_tickets FROM events WHERE id = ?",
                (rs, rowNum) -> new int[]{rs.getInt(1), rs.getInt(2)},
                eventId);
    }

    private record CallResult(int status, String error) {
    }

    private record SmallPlan(long eventId, List<Long> seatIds) {
    }
}
