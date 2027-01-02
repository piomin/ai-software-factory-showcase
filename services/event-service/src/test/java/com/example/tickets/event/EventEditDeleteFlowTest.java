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

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Editing and deleting a draft on the real H2 / Flyway schema (issue #168, req 4.4, 4.7): an edit
 * really rewrites the stored row and resets the free ticket pool, a delete removes only an empty
 * draft so it answers 404 afterwards, and a draft that already sold tickets or a published event is
 * left untouched in the table behind its 409. Runs against its own in-memory database.
 */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.datasource.url=jdbc:h2:mem:eventeditdelete;DB_CLOSE_DELAY=-1"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EventEditDeleteFlowTest {

    private static final long OWNER = 900301L;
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
    void updateDraft_validEdit_persistsNewValuesAndResetsTheFreePool() throws Exception {
        Event event = ownedEvent("Before Edit Fest", EventStatus.DRAFT, 50, 0);
        LocalDateTime newStart = LocalDateTime.now().plusDays(60).withNano(0);

        mockMvc.perform(update(event.getId(), """
                {
                    "name": "After Edit Fest",
                    "description": "rewritten by the organizer",
                    "venue": "New Arena",
                    "city": "Gdansk",
                    "startsAt": "%s",
                    "price": 42.50,
                    "capacity": 300
                }
                """.formatted(newStart)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(event.getId()))
                .andExpect(jsonPath("$.name").value("After Edit Fest"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.capacity").value(300))
                .andExpect(jsonPath("$.availableTickets").value(300))
                .andExpect(jsonPath("$.soldTickets").value(0));

        Event committed = reload(event.getId());
        assertThat(committed.getName()).isEqualTo("After Edit Fest");
        assertThat(committed.getDescription()).isEqualTo("rewritten by the organizer");
        assertThat(committed.getVenue()).isEqualTo("New Arena");
        assertThat(committed.getCity()).isEqualTo("Gdansk");
        assertThat(committed.getPrice()).isEqualByComparingTo(new BigDecimal("42.50"));
        assertThat(committed.getStartsAt()).isEqualTo(newStart);
        assertThat(committed.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(committed.getAvailableTickets()).isEqualTo(300);
        assertThat(committed.getSoldTickets()).isZero();
    }

    @Test
    void updateDraft_capacityBelowAlreadySold_returns400AndKeepsStoredDraft() throws Exception {
        Event event = ownedEvent("Sold Draft", EventStatus.DRAFT, 40, 5);

        mockMvc.perform(update(event.getId(), bodyWithCapacity("\"2099-01-01T19:00:00\"", "3")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.capacity").exists())
                .andExpect(jsonPath("$.detail").value(containsString("5 tickets already sold")));

        Event committed = reload(event.getId());
        assertThat(committed.getName()).isEqualTo("Sold Draft");
        assertThat(committed.getAvailableTickets()).isEqualTo(40);
        assertThat(committed.getSoldTickets()).isEqualTo(5);
    }

    @Test
    void updateEvent_publishedEdit_persistsNewValuesPastDateAndResetsThePool() throws Exception {
        Event event = ownedEvent("Before Published Fest", EventStatus.PUBLISHED, 50, 0);
        LocalDateTime pastStart = LocalDateTime.now().minusDays(10).withNano(0);

        mockMvc.perform(update(event.getId(), """
                {
                    "name": "After Published Fest",
                    "description": "rewritten after going live",
                    "venue": "New Arena",
                    "city": "Gdansk",
                    "startsAt": "%s",
                    "price": 42.50,
                    "capacity": 300
                }
                """.formatted(pastStart)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.capacity").value(300))
                .andExpect(jsonPath("$.availableTickets").value(300));

        Event committed = reload(event.getId());
        assertThat(committed.getName()).isEqualTo("After Published Fest");
        assertThat(committed.getVenue()).isEqualTo("New Arena");
        assertThat(committed.getCity()).isEqualTo("Gdansk");
        assertThat(committed.getStartsAt()).isEqualTo(pastStart);
        assertThat(committed.getPrice()).isEqualByComparingTo(new BigDecimal("42.50"));
        assertThat(committed.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(committed.getAvailableTickets()).isEqualTo(300);
    }

    @Test
    void updateEvent_publishedCapacityBelowSold_returns400AndKeepsStoredEvent() throws Exception {
        Event event = ownedEvent("Sold Published", EventStatus.PUBLISHED, 40, 5);

        mockMvc.perform(update(event.getId(), bodyWithCapacity("\"2099-01-01T19:00:00\"", "3")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.capacity").exists())
                .andExpect(jsonPath("$.detail").value(containsString("3")))
                .andExpect(jsonPath("$.detail").value(containsString("5 tickets already sold")));

        Event committed = reload(event.getId());
        assertThat(committed.getName()).isEqualTo("Sold Published");
        assertThat(committed.getAvailableTickets()).isEqualTo(40);
        assertThat(committed.getSoldTickets()).isEqualTo(5);
    }

    @Test
    void updateEvent_publishedPriceChangeWithSold_returns409AndKeepsStoredPrice() throws Exception {
        Event event = ownedEvent("Sold Published", EventStatus.PUBLISHED, 40, 5);

        mockMvc.perform(update(event.getId(), """
                {
                    "name": "Sold Published",
                    "description": "trying to reprice",
                    "venue": "Arena",
                    "city": "Warsaw",
                    "startsAt": "2099-01-01T19:00:00",
                    "price": 99.99,
                    "capacity": 45
                }
                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Event Price Frozen"))
                .andExpect(jsonPath("$.detail").value(containsString("price is frozen once tickets are reserved")));

        Event committed = reload(event.getId());
        assertThat(committed.getPrice()).isEqualByComparingTo(new BigDecimal("25.00"));
        assertThat(committed.getAvailableTickets()).isEqualTo(40);
    }

    @Test
    void deleteDraft_emptyDraft_returns204AndTheRowGoneAnswers404Afterwards() throws Exception {
        Event event = ownedEvent("Empty Draft", EventStatus.DRAFT, 120, 0);
        long id = event.getId();

        mockMvc.perform(delete("/api/events/" + id + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/events/" + id + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Event Not Found"));

        assertThat(eventRepository.existsById(id)).isFalse();
    }

    @Test
    void deleteDraft_draftWithSoldTickets_returns409AndStaysInTheTable() throws Exception {
        Event event = ownedEvent("Sold Draft", EventStatus.DRAFT, 40, 6);

        mockMvc.perform(delete("/api/events/" + event.getId() + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Event Has Tickets"))
                .andExpect(jsonPath("$.detail").value(containsString("6 tickets taken")))
                .andExpect(jsonPath("$.detail").value(containsString("cancel")));

        assertThat(reload(event.getId()).getName()).isEqualTo("Sold Draft");
    }

    @Test
    void deleteDraft_publishedEvent_returns409AndStaysInTheTable() throws Exception {
        Event event = ownedEvent("Published Fest", EventStatus.PUBLISHED, 40, 0);

        mockMvc.perform(delete("/api/events/" + event.getId() + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Illegal Event Status Transition"))
                .andExpect(jsonPath("$.currentStatus").value("PUBLISHED"));

        assertThat(reload(event.getId()).getStatus()).isEqualTo(EventStatus.PUBLISHED);
    }

    private Event ownedEvent(String name, EventStatus status, int available, int sold) {
        Event event = new Event();
        event.setName(name);
        event.setVenue("Arena");
        event.setCity("Warsaw");
        event.setPrice(new BigDecimal("25.00"));
        event.setStartsAt(LocalDateTime.now().plusDays(30));
        event.setStatus(status);
        event.setOwnerId(OWNER);
        event.setAvailableTickets(available);
        event.setSoldTickets(sold);
        event.setCancellationPending(false);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private static String bodyWithCapacity(String startsAt, String capacity) {
        return """
                {
                    "name": "Reduced Capacity",
                    "description": "shrinking the pool below the sold tickets",
                    "venue": "Arena",
                    "city": "Warsaw",
                    "startsAt": %s,
                    "price": 25.00,
                    "capacity": %s
                }
                """.formatted(startsAt, capacity);
    }

    private Event reload(long id) {
        return eventRepository.findById(id).orElseThrow();
    }

    private MockHttpServletRequestBuilder update(long id, String body) {
        return put("/api/events/" + id + "/management")
                .header(USER_ID_HEADER, String.valueOf(OWNER))
                .header(USER_ROLE_HEADER, ORGANIZER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON);
    }
}
