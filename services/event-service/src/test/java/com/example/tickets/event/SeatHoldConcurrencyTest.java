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
                        int status = mockMvc.perform(post("/api/events/" + eventId + "/seat-hold")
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

        assertThat(heldSeatCount()).as("the seat is held exactly once, no matter how many callers raced")
                .isEqualTo(1);
    }

    private long heldSeatCount() {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM seats WHERE status = 'HELD'", Long.class);
        return count == null ? 0 : count;
    }

    private record CallResult(int status, String error) {
    }
}
