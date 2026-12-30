package com.example.tickets.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end organizer flow on the real H2 / Flyway schema (issue #158): a reservation raises
 * {@code soldTickets} and lowers {@code availableTickets}, a release moves them back, the organizer
 * reads both through {@code GET /api/events/mine} and {@code GET /api/events/{id}/management}, and
 * a foreign / ownerless / unknown id all answer with the very same 404 body. No {@code @Transactional}
 * so the committed state is visible to each request; created rows are removed afterwards.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=none")
class OwnedEventsFlowTest {

    private static final long OWNER = 900101L;
    private static final long OTHER_ORGANIZER = 900102L;
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventRepository eventRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<Long> createdEventIds = new ArrayList<>();
    private MockMvc mockMvc;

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
    void reservationThenRelease_movesSoldAndAvailableCounters() throws Exception {
        Event event = ownedEvent("Flow Fest", EventStatus.PUBLISHED, 10, 0, OWNER);

        mockMvc.perform(post("/internal/events/" + event.getId() + "/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tickets\": 3}"))
                .andExpect(status().isCreated());

        JsonNode afterReserve = mineEvent(event.getId());
        assertThat(afterReserve.path("soldTickets").asInt()).isEqualTo(3);
        assertThat(afterReserve.path("availableTickets").asInt()).isEqualTo(7);
        assertThat(afterReserve.path("capacity").asInt()).isEqualTo(10);

        mockMvc.perform(post("/internal/events/" + event.getId() + "/ticket-release")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tickets\": 3}"))
                .andExpect(status().isNoContent());

        JsonNode afterRelease = mineEvent(event.getId());
        assertThat(afterRelease.path("soldTickets").asInt()).isZero();
        assertThat(afterRelease.path("availableTickets").asInt()).isEqualTo(10);
        assertThat(afterRelease.path("capacity").asInt()).isEqualTo(10);
    }

    @Test
    void management_exposesDescriptionAndCancelReasonForOwnedEvent() throws Exception {
        Event event = ownedEvent("Managed Fest", EventStatus.DRAFT, 50, 10, OWNER);
        event.setDescription("Draft with notes");
        event.setCancelReason("Pending review");
        event.setCancellationPending(true);
        eventRepository.saveAndFlush(event);

        mockMvc.perform(get("/api/events/" + event.getId() + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Draft with notes"))
                .andExpect(jsonPath("$.cancelReason").value("Pending review"))
                .andExpect(jsonPath("$.cancellationPending").value(true))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.availableTickets").value(50))
                .andExpect(jsonPath("$.soldTickets").value(10))
                .andExpect(jsonPath("$.capacity").value(60))
                .andExpect(jsonPath("$.ownerId").value(OWNER));
    }

    @Test
    void foreignOwnerAndOwnerlessAndUnknownId_shareTheSame404Body() throws Exception {
        Event event = ownedEvent("Visibility Fest", EventStatus.DRAFT, 10, 0, OTHER_ORGANIZER);
        long id = event.getId();

        String foreignBody = managementAsOwner(id);

        event.setOwnerId(null);
        eventRepository.saveAndFlush(event);
        String ownerlessBody = managementAsOwner(id);

        eventRepository.deleteById(id);
        String unknownBody = managementAsOwner(id);

        assertThat(ownerlessBody).isEqualTo(foreignBody);
        assertThat(unknownBody).isEqualTo(foreignBody);
        assertThat(foreignBody).contains("\"status\":404");
    }

    private String managementAsOwner(long id) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/events/" + id + "/management")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isNotFound())
                .andReturn();
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private JsonNode mineEvent(long id) throws Exception {
        String body = mockMvc.perform(get("/api/events/mine")
                        .header(USER_ID_HEADER, String.valueOf(OWNER))
                        .header(USER_ROLE_HEADER, ORGANIZER))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        for (JsonNode event : objectMapper.readTree(body)) {
            if (event.path("id").asLong() == id) {
                return event;
            }
        }
        throw new AssertionError("Event " + id + " missing from GET /api/events/mine");
    }

    private Event ownedEvent(String name, EventStatus status, int available, int sold, long owner) {
        Event event = new Event();
        event.setName(name);
        event.setVenue("Arena");
        event.setCity("Warsaw");
        event.setPrice(new BigDecimal("25.00"));
        event.setStartsAt(LocalDateTime.now().plusDays(45));
        event.setStatus(status);
        event.setOwnerId(owner);
        event.setAvailableTickets(available);
        event.setSoldTickets(sold);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }
}
