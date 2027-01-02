package com.example.tickets.booking;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Slice test of the either-or rule of issue #150 (req 4.4, assumption 5): a create request carries
 * seat ids or a ticket count, never both and never neither. All four cases are rejected before any
 * reservation happens, so the mocked collaborators must stay untouched.
 */
@WebMvcTest(BookingController.class)
class BookingSeatRequestValidationTest {

    private static final String CUSTOMER_ID = "X-Customer-Id";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private BookingRepository bookingRepository;

    @MockitoBean
    private BookingSeatRepository bookingSeatRepository;

    @MockitoBean
    private EventServiceClient eventServiceClient;

    @MockitoBean
    private BookingService bookingService;

    @MockitoBean
    private Clock clock;

    private org.springframework.test.web.servlet.ResultActions create(String body) throws Exception {
        return mockMvc.perform(post("/api/bookings")
                .header(CUSTOMER_ID, 7)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /**
     * Negative case: seat ids and a ticket count in the same request are ambiguous and answered
     * with an RFC 9457 body, not by silently preferring one of them.
     */
    @Test
    void createBooking_seatsAndTickets_returns400() throws Exception {
        create("""
                {
                    "eventId": 1,
                    "tickets": 2,
                    "seats": [101, 102]
                }
                """)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Invalid Booking Request"))
                .andExpect(jsonPath("$.detail").value(
                        "Provide either the seats to book or the number of tickets, not both"));
        verifyNoInteractions(bookingRepository, bookingSeatRepository, eventServiceClient);
    }

    /**
     * Negative case: without seats and without tickets there is nothing to reserve. Tickets lost
     * their @NotNull with issue #150, so this rule is what keeps the old 400 alive.
     */
    @Test
    void createBooking_neitherSeatsNorTickets_returns400() throws Exception {
        create("""
                {
                    "eventId": 1
                }
                """)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Invalid Booking Request"))
                .andExpect(jsonPath("$.detail").value(
                        "Provide either the seats to book or the number of tickets"));
        verifyNoInteractions(bookingRepository, bookingSeatRepository, eventServiceClient);
    }

    /**
     * Negative case: more than 10 seat ids is out of the booking window and rejected by Bean
     * Validation, so event-service is never asked.
     */
    @Test
    void createBooking_elevenSeats_returns400() throws Exception {
        create("""
                {
                    "eventId": 1,
                    "seats": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11]
                }
                """)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("seats"));
        verifyNoInteractions(bookingRepository, bookingSeatRepository, eventServiceClient);
    }

    /**
     * Negative case: an empty seat list reserves nothing and is rejected as well, so it cannot be
     * mistaken for a legacy ticket-count request.
     */
    @Test
    void createBooking_emptySeatList_returns400() throws Exception {
        create("""
                {
                    "eventId": 1,
                    "seats": []
                }
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("seats"));
        verifyNoInteractions(bookingRepository, bookingSeatRepository, eventServiceClient);
    }

    /**
     * Negative case: a null inside the seat list is rejected by the element constraint instead of
     * being forwarded to event-service.
     */
    @Test
    void createBooking_nullSeatId_returns400() throws Exception {
        create("""
                {
                    "eventId": 1,
                    "seats": [101, null]
                }
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andExpect(jsonPath("$.fieldErrors[0].field")
                        .value(org.hamcrest.Matchers.startsWith("seats")));
        verifyNoInteractions(bookingRepository, bookingSeatRepository, eventServiceClient);
    }
}
