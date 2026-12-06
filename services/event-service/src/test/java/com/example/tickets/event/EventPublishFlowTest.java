package com.example.tickets.event;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Publishing an event on the real H2 / Flyway schema (issue #163, req 3.3-3.6, N6): the committed
 * status is what the organizer reads back afterwards, a past start is refused without touching the
 * stored draft, and two callers that publish the same draft in parallel race through the
 * {@code @Version} column so exactly one of them is told the event is published. Runs against its
 * own in-memory database with a generous H2 lock timeout, because the race makes the two writers
 * wait for each other's row lock for a moment.
 */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.datasource.url=jdbc:h2:mem:eventpublish;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EventPublishFlowTest {

    private static final long OWNER = 900201L;
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventRepository eventRepository;

    private MockMvc mockMvc;
    private final List<Long> createdEventIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @AfterEach
    void cleanUp() {
        createdEventIds.forEach(id -> {
            if (eventRepository.existsById(id)) {
                eventRepository.deleteById(id);
            }
        });
        createdEventIds.clear();
    }

    @Test
    void publish_draft_commitsPublishedStatusAndTheOrganizerReadSeesIt() throws Exception {
        Event event = ownedEvent("Publish Fest", EventStatus.DRAFT, LocalDateTime.now().plusDays(45));

        mockMvc.perform(publish(event.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(event.getId()))
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.ownerId").value(OWNER))
                .andExpect(jsonPath("$.capacity").value(45))
                .andExpect(jsonPath("$.availableTickets").value(40))
                .andExpect(jsonPath("$.soldTickets").value(5));

        mockMvc.perform(get("/api/events/" + event.getId() + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        Event committed = reload(event.getId());
        assertThat(committed.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(committed.getVersion()).as("exactly one versioned write committed").isEqualTo(1);
    }

    @Test
    void publish_draftWithPastStart_returns400AndKeepsTheStoredDraft() throws Exception {
        Event event = ownedEvent("Too Late Fest", EventStatus.DRAFT, LocalDateTime.now().minusDays(7));

        mockMvc.perform(publish(event.getId()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.startsAt").exists())
                .andExpect(jsonPath("$.detail").value(containsString("event date must be in the future")));

        assertThat(reload(event.getId()).getStatus()).isEqualTo(EventStatus.DRAFT);
    }

    @Test
    void publish_alreadyPublishedEvent_returns409NamingBothStatuses() throws Exception {
        Event event = ownedEvent("Twice Fest", EventStatus.DRAFT, LocalDateTime.now().plusDays(30));
        mockMvc.perform(publish(event.getId())).andExpect(status().isOk());

        mockMvc.perform(publish(event.getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Illegal Event Status Transition"))
                .andExpect(jsonPath("$.currentStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.requestedStatus").value("PUBLISHED"));

        Event committed = reload(event.getId());
        assertThat(committed.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(committed.getVersion()).as("the rejected publish wrote nothing").isEqualTo(1);
    }

    @Test
    void publish_cancelledEvent_returns409AndKeepsItCancelled() throws Exception {
        Event event = ownedEvent("Cancelled Fest", EventStatus.CANCELLED, LocalDateTime.now().plusDays(30));

        mockMvc.perform(publish(event.getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.currentStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.requestedStatus").value("PUBLISHED"));

        assertThat(reload(event.getId()).getStatus()).isEqualTo(EventStatus.CANCELLED);
    }

    @Test
    void concurrentPublishOfOneDraft_exactlyOneCallerGets200AndTheOther409() throws Exception {
        Event event = ownedEvent("Race Fest", EventStatus.DRAFT, LocalDateTime.now().plusDays(60));
        long id = event.getId();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<CallResult>> futures = new ArrayList<>();
            for (int caller = 0; caller < 2; caller++) {
                Callable<CallResult> call = () -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        int status = mockMvc.perform(publish(id))
                                .andReturn().getResponse().getStatus();
                        return new CallResult(status, null);
                    } catch (Exception ex) {
                        return new CallResult(-1, ex.toString());
                    }
                };
                futures.add(executor.submit(call));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("both publishers reached the barrier").isTrue();
            start.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<CallResult> future : futures) {
                CallResult result = future.get(30, TimeUnit.SECONDS);
                assertThat(result.error()).as("no caller may fail with an unexpected error").isNull();
                statuses.add(result.status());
            }

            assertThat(statuses).as("one publish wins, the other is told the event changed")
                    .containsExactlyInAnyOrder(200, 409);
        } finally {
            executor.shutdownNow();
        }

        Event committed = reload(id);
        assertThat(committed.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(committed.getVersion()).as("the draft was written exactly once").isEqualTo(1);
    }

    private Event ownedEvent(String name, EventStatus status, LocalDateTime startsAt) {
        Event event = new Event();
        event.setName(name);
        event.setVenue("Arena");
        event.setCity("Warsaw");
        event.setPrice(new BigDecimal("25.00"));
        event.setStartsAt(startsAt);
        event.setStatus(status);
        event.setOwnerId(OWNER);
        event.setAvailableTickets(40);
        event.setSoldTickets(5);
        event.setCancellationPending(false);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private Event reload(long id) {
        return eventRepository.findById(id).orElseThrow();
    }

    private MockHttpServletRequestBuilder publish(long id) {
        return post("/api/events/" + id + "/publish")
                .header(USER_ID_HEADER, String.valueOf(OWNER))
                .header(USER_ROLE_HEADER, ORGANIZER)
                .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON);
    }

    private record CallResult(int status, String error) {
    }
}
