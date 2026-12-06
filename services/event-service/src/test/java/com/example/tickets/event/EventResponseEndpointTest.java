package com.example.tickets.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=none")
class EventResponseEndpointTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private EventRepository eventRepository;

    @MockitoBean
    private SeatRepository seatRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @Test
    void listEvents_returnsMappedJsonFields() throws Exception {
        when(eventRepository.findAll()).thenReturn(List.of(
                new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 5000, new BigDecimal("50.00"))
        ));

        String body = mockMvc.perform(get("/api/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].name").value("Rock Fest 2025"))
                .andExpect(jsonPath("$[0].venue").value("Main Stadium"))
                .andExpect(jsonPath("$[0].date").value("2025-06-15"))
                .andExpect(jsonPath("$[0].availableTickets").value(5000))
                .andExpect(jsonPath("$[0].price").exists())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("\"price\":50.00");
    }

    @Test
    void listEvents_doesNotExposeJpaVersionField() throws Exception {
        when(eventRepository.findAll()).thenReturn(List.of(
                new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 5000, new BigDecimal("50.00"))
        ));

        String body = mockMvc.perform(get("/api/events"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("version");
    }

    @Test
    void getEvent_found_returnsMappedJsonFields() throws Exception {
        when(eventRepository.findById(2L)).thenReturn(Optional.of(
                new Event(2L, "Jazz Evening", "Blue Note Club", LocalDate.of(2025, 7, 20), 200, new BigDecimal("120.00"))
        ));

        mockMvc.perform(get("/api/events/2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(2))
                .andExpect(jsonPath("$.name").value("Jazz Evening"))
                .andExpect(jsonPath("$.venue").value("Blue Note Club"))
                .andExpect(jsonPath("$.date").value("2025-07-20"))
                .andExpect(jsonPath("$.availableTickets").value(200))
                .andExpect(jsonPath("$.price").exists());
    }

    @Test
    void listEvents_reportsDerivedFreeSeatCountWhenEventHasSeats() throws Exception {
        when(eventRepository.findAll()).thenReturn(List.of(
                new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 5000, new BigDecimal("50.00"))
        ));
        when(seatRepository.countAvailabilityByEventIds(List.of(1L), SeatStatus.FREE))
                .thenReturn(List.of(new SeatAvailability(1L, 5000L, 4800L)));

        mockMvc.perform(get("/api/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].availableTickets").value(4800));
    }

    @Test
    void getEvent_reportsDerivedFreeSeatCountWhenEventHasSeats() throws Exception {
        when(eventRepository.findById(2L)).thenReturn(Optional.of(
                new Event(2L, "Jazz Evening", "Blue Note Club", LocalDate.of(2025, 7, 20), 200, new BigDecimal("120.00"))
        ));
        when(seatRepository.countAvailabilityByEventId(2L, SeatStatus.FREE))
                .thenReturn(Optional.of(new SeatAvailability(2L, 200L, 150L)));

        mockMvc.perform(get("/api/events/2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableTickets").value(150));
    }

    @Test
    void getEvent_noSeatPlan_fallsBackToStoredCounter() throws Exception {
        when(eventRepository.findById(3L)).thenReturn(Optional.of(
                new Event(3L, "Classical Symphony", "Concert Hall", LocalDate.of(2025, 8, 10), 800, new BigDecimal("75.50"))
        ));
        when(seatRepository.countAvailabilityByEventId(3L, SeatStatus.FREE))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/api/events/3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableTickets").value(800));
    }

    @Test
    void getEvent_unknownEvent_returns404ProblemDetail() throws Exception {
        when(eventRepository.findById(999L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/events/999"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andExpect(jsonPath("$.detail").value("Event not found for id: 999"));
    }
}
