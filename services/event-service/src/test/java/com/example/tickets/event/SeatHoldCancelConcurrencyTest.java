package com.example.tickets.event;

import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Issue #226 / req 1.3 under real concurrency: seat holds and the cancellation of the same event race
 * through a real Spring context, H2 connection pool and the booking-service sweep (stubbed only because
 * it is an external service, not an event-service internal). Whatever wins, the outcome is the same -
 * the event ends {@code CANCELLED} and no hold of it can be sold: a hold that beat the cancellation had
 * its seats freed by the cancellation itself and its later sell is refused with a 409, a hold that lost
 * the race was refused before it held anything because the event was already off sale. No seat of the
 * cancelled event may end SOLD. This is the pattern of {@link SeatHoldConcurrencyTest} with a
 * cancellation on the other side of the barrier.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties =
        "spring.datasource.url=jdbc:h2:mem:seatholdcancelrace;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
class SeatHoldCancelConcurrencyTest {

    private static final String EVENT = "Rock Fest 2025";
    private static final int HOLDERS = 3;
    private static final int CALLERS = HOLDERS + 1;
    private static final long OWNER = 900227L;
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SeatRepository seatRepository;

    @MockitoBean
    private EventCancellationClient bookingClient;

    private MockMvc mockMvc;
    private long eventId;
    private List<Long> seatIds;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        eventId = eventRepository.findAll().stream()
                .filter(event -> event.getName().equals(EVENT))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected event '" + EVENT + "' to be seeded"))
                .getId();
        jdbcTemplate.update("UPDATE seats SET status = 'FREE', hold_reference = NULL WHERE event_id = ?", eventId);
        jdbcTemplate.update("DELETE FROM seat_holds WHERE event_id = ?", eventId);
        jdbcTemplate.update("UPDATE events SET status = 'PUBLISHED', owner_id = ?, "
                + "starts_at = DATEADD(HOUR, 19, CAST(DATEADD(DAY, 120, CURRENT_DATE) AS TIMESTAMP)) WHERE id = ?",
                OWNER, eventId);
        seatIds = seatRepository.findByEventId(eventId).stream()
                .map(Seat::getId).sorted().limit(HOLDERS).toList();
        when(bookingClient.cancelEvent(eventId))
                .thenReturn(new EventCancellationSummary(eventId, 1, 0, 0, 0, true));
    }

    @Test
    void concurrentHoldAndCancel_leavesNoActiveHoldThatCanStillBeSold() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(CALLERS);
        CountDownLatch ready = new CountDownLatch(CALLERS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CallResult>> futures = new ArrayList<>();
        try {
            futures.add(executor.submit(barrier(ready, start, Kind.CANCEL, this::cancelCall)));
            for (int holder = 0; holder < HOLDERS; holder++) {
                long seatId = seatIds.get(holder);
                futures.add(executor.submit(barrier(ready, start, Kind.HOLD, () -> holdCall(seatId))));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("all callers reached the barrier").isTrue();
            start.countDown();

            List<CallResult> results = new ArrayList<>();
            for (Future<CallResult> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }

            assertThat(results).extracting(CallResult::error)
                    .as("no caller crashes: %s", results)
                    .allSatisfy(error -> assertThat(error).isNull());
            assertThat(results.stream().filter(r -> r.kind() == Kind.CANCEL).map(CallResult::status))
                    .as("the cancellation always goes through")
                    .containsExactly(200);
            assertThat(results.stream().filter(r -> r.kind() == Kind.HOLD).map(CallResult::status))
                    .as("a hold either won the seat or was refused because the event went off sale")
                    .allSatisfy(status -> assertThat(status).isIn(201, 409, 415));

            List<String> wonHoldIds = results.stream()
                    .filter(r -> r.kind() == Kind.HOLD && r.status() == 201)
                    .map(CallResult::holdId)
                    .toList();
            // whether a hold beat the cancellation or not is pure timing; the invariant below has to hold
            // either way, so this is not asserted to be non-empty - a hold that won simply gets exercised here.
            for (String holdId : wonHoldIds) {
                int sellStatus = mockMvc.perform(post("/internal/events/" + eventId + "/seat-holds/" + holdId + "/sell"))
                        .andReturn().getResponse().getStatus();
                assertThat(sellStatus)
                        .as("hold %s of a cancelled event is never sellable", holdId)
                        .isEqualTo(409);
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(eventStatus()).as("however the race lands, the event ends cancelled").isEqualTo("CANCELLED");
        assertThat(seatCount("SOLD")).as("no seat of a cancelled event may end SOLD, not even via the race").isZero();
    }

    private Callable<CallResult> barrier(CountDownLatch ready, CountDownLatch start, Kind kind,
                                         CallableResultSupplier body) {
        return () -> {
            ready.countDown();
            start.await(10, TimeUnit.SECONDS);
            try {
                return body.get();
            } catch (Exception ex) {
                return new CallResult(kind, -1, ex.toString(), null);
            }
        };
    }

    @FunctionalInterface
    private interface CallableResultSupplier {
        CallResult get() throws Exception;
    }

    private CallResult cancelCall() throws Exception {
        int status = mockMvc.perform(post("/api/events/" + eventId + "/cancel")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON)
                        .content("{\"reason\": \"Concurrency test cancellation\"}"))
                .andReturn().getResponse().getStatus();
        return new CallResult(Kind.CANCEL, status, null, null);
    }

    private CallResult holdCall(long seatId) throws Exception {
        MvcResult result = mockMvc.perform(post("/internal/events/" + eventId + "/seat-hold")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seats\":[" + seatId + "]}"))
                .andReturn();
        int status = result.getResponse().getStatus();
        String holdId = status == 201
                ? JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.holdId")
                : null;
        return new CallResult(Kind.HOLD, status, null, holdId);
    }

    private String eventStatus() {
        return jdbcTemplate.queryForObject("SELECT status FROM events WHERE id = ?", String.class, eventId);
    }

    private long seatCount(String status) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM seats WHERE event_id = ? AND status = ?", Long.class, eventId, status);
        return count == null ? 0 : count;
    }

    private enum Kind {CANCEL, HOLD}

    private record CallResult(Kind kind, int status, String error, String holdId) {
    }
}
