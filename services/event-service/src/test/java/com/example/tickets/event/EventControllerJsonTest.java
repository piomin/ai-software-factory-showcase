package com.example.tickets.event;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Public browsing against the migrated seed data, so the visibility rules are checked with the rows
 * the application really ships with (issue #115, requirements 6.1-6.3 and N4).
 */
@SpringBootTest
class EventControllerJsonTest {

    private static final String SEEDED_EVENT = "Rock Fest 2025";
    private static final String DRAFT_EVENT = "Studio Sessions";
    private static final String CANCELLED_EVENT = "Opera Gala";
    private static final String STARTED_EVENT = "Harbour Lights";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventRepository eventRepository;

    @Test
    void listEvents_exposesPriceWithTwoDecimals() throws Exception {
        String body = mockMvc().perform(get("/api/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].price").exists())
                .andExpect(jsonPath("$[1].price").exists())
                .andExpect(jsonPath("$[2].price").exists())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("\"price\":50.00");
    }

    @Test
    void getEvent_exposesPriceWithTwoDecimals() throws Exception {
        String body = mockMvc().perform(get("/api/events/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").exists())
                .andExpect(jsonPath("$.name").value("Rock Fest 2025"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("\"price\":50.00");
    }

    @Test
    void listEvents_showsCityDescriptionAndStatusOfSeededEvent() throws Exception {
        mockMvc().perform(get("/api/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name == '" + SEEDED_EVENT + "')].city").value(contains("Warsaw")))
                .andExpect(jsonPath("$[?(@.name == '" + SEEDED_EVENT + "')].description").isNotEmpty())
                .andExpect(jsonPath("$[?(@.name == '" + SEEDED_EVENT + "')].status").value(contains("PUBLISHED")));
    }

    @Test
    void listEvents_hidesDraftAndCancelledEvents() throws Exception {
        String body = mockMvc().perform(get("/api/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name")
                        .value(containsInAnyOrder(SEEDED_EVENT, "Jazz Evening", "Classical Symphony", STARTED_EVENT)))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain(DRAFT_EVENT).doesNotContain(CANCELLED_EVENT);
    }

    @Test
    void listEvents_reportsEventThatAlreadyStartedAsFinished() throws Exception {
        mockMvc().perform(get("/api/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name == '" + STARTED_EVENT + "')].status").value(contains("FINISHED")));
    }

    @Test
    void getEvent_draftCancelledAndUnknownId_giveTheSameProblemDetail() throws Exception {
        long draftId = eventIdByName(DRAFT_EVENT);
        long cancelledId = eventIdByName(CANCELLED_EVENT);
        String unknown = problemDetailOf(987654L);

        // Same document, only the id it echoes differs: the shape of the answer gives nothing away.
        assertThat(problemDetailOf(draftId)).isEqualTo(unknown.replace("987654", Long.toString(draftId)));
        assertThat(problemDetailOf(cancelledId)).isEqualTo(unknown.replace("987654", Long.toString(cancelledId)));
    }

    @Test
    void getEvent_startedEvent_isServedAsFinished() throws Exception {
        mockMvc().perform(get("/api/events/" + eventIdByName(STARTED_EVENT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FINISHED"));
    }

    @Test
    void reserveTickets_onCancelledEvent_isRejectedAndKeepsAvailability() throws Exception {
        long id = eventIdByName(CANCELLED_EVENT);
        int before = availableTickets(id);

        mockMvc().perform(post("/internal/events/" + id + "/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "tickets": 2
                                }
                                """))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.title").value("Event Not Reservable"));

        assertThat(availableTickets(id)).isEqualTo(before);
    }

    @Test
    void reserveTickets_onDraftEvent_isRejected() throws Exception {
        mockMvc().perform(post("/internal/events/" + eventIdByName(DRAFT_EVENT) + "/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "tickets": 2
                                }
                                """))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.title").value("Event Not Reservable"));
    }

    @Test
    void reserveTickets_onEventThatAlreadyStarted_isRejected() throws Exception {
        mockMvc().perform(post("/internal/events/" + eventIdByName(STARTED_EVENT) + "/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "tickets": 2
                                }
                                """))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.title").value("Event Not Reservable"));
    }

    private String problemDetailOf(long id) throws Exception {
        return mockMvc().perform(get("/api/events/" + id))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private int availableTickets(long id) {
        return eventRepository.findById(id).orElseThrow().getAvailableTickets();
    }

    private long eventIdByName(String name) {
        return eventRepository.findAll()
                .stream()
                .filter(event -> event.getName().equals(name))
                .mapToLong(Event::getId)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected '" + name + "' to be seeded by V8"));
    }

    private MockMvc mockMvc() {
        return MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }
}
