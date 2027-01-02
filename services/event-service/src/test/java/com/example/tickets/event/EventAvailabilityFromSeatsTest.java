package com.example.tickets.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Transactional
class EventAvailabilityFromSeatsTest {

    private static final LocalDate STARTS_IN_FUTURE = LocalDate.now().plusDays(60);

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SectorRepository sectorRepository;

    @Autowired
    private SeatRepository seatRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @Test
    void holdingSeatRowsDirectly_reducesReportedAvailabilityOnBothEndpoints() throws Exception {
        Event event = eventWithSeats("Seat Fest", 5, 5);

        assertThat(availableTicketsInList("Seat Fest")).isEqualTo(5);

        List<Seat> seats = seatRepository.findByEventId(event.getId());
        seats.subList(0, 3).forEach(seat -> seat.setStatus(SeatStatus.HELD));
        seatRepository.saveAll(seats);
        seatRepository.flush();

        mockMvc.perform(get("/api/events/" + event.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableTickets").value(2));
        assertThat(availableTicketsInList("Seat Fest")).isEqualTo(2);
    }

    @Test
    void legacyReservation_stillReservesAndKeepsAvailabilityViewsConsistent() throws Exception {
        Event event = eventWithSeats("Legacy Fest", 5, 5);

        mockMvc.perform(post("/internal/events/" + event.getId() + "/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "tickets": 2
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ticketsReserved").value(2))
                .andExpect(jsonPath("$.availableTickets").value(3));

        mockMvc.perform(get("/api/events/" + event.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableTickets").value(3));
        assertThat(availableTicketsInList("Legacy Fest")).isEqualTo(3);
        assertThat(seatRepository.countByEventIdAndStatus(event.getId(), SeatStatus.FREE)).isEqualTo(3);

        mockMvc.perform(post("/internal/events/" + event.getId() + "/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "tickets": 4
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Not enough tickets available")));

        mockMvc.perform(get("/api/events/" + event.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableTickets").value(3));
        assertThat(availableTicketsInList("Legacy Fest")).isEqualTo(3);
    }

    @Test
    void eventWithoutSeatPlan_rendersWithStoredCounterAndDoesNotCrash() throws Exception {
        Event event = eventRepository.saveAndFlush(published(new Event(null, "No Plan Fest", "Garage",
                STARTS_IN_FUTURE, 42, new BigDecimal("5.00"))));

        mockMvc.perform(get("/api/events/" + event.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableTickets").value(42));
        assertThat(availableTicketsInList("No Plan Fest")).isEqualTo(42);
    }

    private Event eventWithSeats(String name, int seatCount, int storedAvailableTickets) {
        Event event = eventRepository.saveAndFlush(published(new Event(null, name, "Hall",
                STARTS_IN_FUTURE, storedAvailableTickets, new BigDecimal("10.00"))));
        Sector sector = sectorRepository.saveAndFlush(new Sector(event.getId(), "Standard", new BigDecimal("10.00")));
        for (int number = 1; number <= seatCount; number++) {
            seatRepository.saveAndFlush(new Seat(event.getId(), sector, "A", number));
        }
        return event;
    }

    /**
     * The public endpoints of issue #115 only serve published events that have not started, so a
     * fixture that browses or reserves an event has to be one of those.
     */
    private static Event published(Event event) {
        event.setStatus(EventStatus.PUBLISHED);
        return event;
    }

    private int availableTicketsInList(String eventName) throws Exception {
        String body = mockMvc.perform(get("/api/events"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        for (JsonNode event : objectMapper.readTree(body)) {
            if (eventName.equals(event.path("name").asText())) {
                return event.path("availableTickets").asInt();
            }
        }
        throw new AssertionError("Event '" + eventName + "' missing from GET /api/events");
    }
}
