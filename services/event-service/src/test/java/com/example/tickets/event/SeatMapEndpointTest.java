package com.example.tickets.event;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(EventController.class)
@Import(TimeConfiguration.class)
class SeatMapEndpointTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventRepository eventRepository;

    @MockitoBean
    private SectorRepository sectorRepository;

    @MockitoBean
    private SeatRepository seatRepository;

    @MockitoBean
    private EventAvailabilityService availabilityService;

    @MockitoBean
    private TicketCountService ticketCountService;

    @Test
    void getSeatMap_returnsAllSectorsRowsAndSeatsWithStatuses() throws Exception {
        when(eventRepository.findPublicById(1L)).thenReturn(Optional.of(
                new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 3, new BigDecimal("50.00"))
        ));
        Sector standard = new Sector(1L, 1L, "Standard", new BigDecimal("50.00"));
        Sector balcony = new Sector(2L, 1L, "Balcony", new BigDecimal("80.00"));
        when(sectorRepository.findByEventId(1L)).thenReturn(List.of(standard, balcony));
        when(seatRepository.findByEventId(1L)).thenReturn(List.of(
                new Seat(10L, 1L, standard, "A", 1, SeatStatus.FREE, null),
                new Seat(11L, 1L, standard, "A", 2, SeatStatus.HELD, "hold-1"),
                new Seat(20L, 1L, balcony, "B", 1, SeatStatus.SOLD, "order-1")
        ));

        mockMvc.perform(get("/api/events/1/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(1))
                .andExpect(jsonPath("$.sectors.length()").value(2))
                .andExpect(jsonPath("$.sectors[0].id").value(1))
                .andExpect(jsonPath("$.sectors[0].name").value("Standard"))
                .andExpect(jsonPath("$.sectors[0].price").value(50.00))
                .andExpect(jsonPath("$.sectors[1].id").value(2))
                .andExpect(jsonPath("$.sectors[1].name").value("Balcony"))
                .andExpect(jsonPath("$.sectors[1].price").value(80.00))
                .andExpect(jsonPath("$.seats.length()").value(3))
                .andExpect(jsonPath("$.seats[0].id").value(10))
                .andExpect(jsonPath("$.seats[0].sectorId").value(1))
                .andExpect(jsonPath("$.seats[0].sectorName").value("Standard"))
                .andExpect(jsonPath("$.seats[0].row").value("A"))
                .andExpect(jsonPath("$.seats[0].number").value(1))
                .andExpect(jsonPath("$.seats[0].status").value("FREE"))
                .andExpect(jsonPath("$.seats[0].price").value(50.00))
                .andExpect(jsonPath("$.seats[1].status").value("HELD"))
                .andExpect(jsonPath("$.seats[2].sectorName").value("Balcony"))
                .andExpect(jsonPath("$.seats[2].row").value("B"))
                .andExpect(jsonPath("$.seats[2].status").value("SOLD"))
                .andExpect(jsonPath("$.seats[2].price").value(80.00));
    }

    @Test
    void getSeatMap_doesNotExposeHoldReference() throws Exception {
        when(eventRepository.findPublicById(1L)).thenReturn(Optional.of(
                new Event(1L, "Rock Fest 2025", "Main Stadium", LocalDate.of(2025, 6, 15), 1, new BigDecimal("50.00"))
        ));
        Sector standard = new Sector(1L, 1L, "Standard", new BigDecimal("50.00"));
        when(sectorRepository.findByEventId(1L)).thenReturn(List.of(standard));
        when(seatRepository.findByEventId(1L)).thenReturn(List.of(
                new Seat(11L, 1L, standard, "A", 2, SeatStatus.HELD, "secret-hold-ref")
        ));

        String body = mockMvc.perform(get("/api/events/1/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seats[0].status").value("HELD"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        org.assertj.core.api.Assertions.assertThat(body)
                .doesNotContain("secret-hold-ref")
                .doesNotContain("holdReference");
    }

    @Test
    void getSeatMap_unknownEvent_returns404ProblemDetail() throws Exception {
        when(eventRepository.findPublicById(999L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/events/999/seats"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andExpect(jsonPath("$.detail").value("Event not found for id: 999"));
    }

    /**
     * A DRAFT row exists in the table but is filtered out by {@code findPublicById}, so the seat map
     * is answered exactly like the 404 of an unknown id and never reads sectors or seats (issue #215).
     */
    @Test
    void getSeatMap_draftEvent_returnsThe404OfAnUnknownId() throws Exception {
        when(eventRepository.findPublicById(7L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/events/7/seats"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andExpect(jsonPath("$.detail").value("Event not found for id: 7"));

        verifyNoInteractions(sectorRepository, seatRepository);
    }
}
