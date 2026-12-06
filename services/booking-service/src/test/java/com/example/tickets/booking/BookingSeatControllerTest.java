package com.example.tickets.booking;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Seat-based reservations (issue #150, req 4.4/4.5): the seats held on event-service are stored
 * with the booking and come back in every booking response together with the hold reference. Runs
 * against the real Flyway schema so the V5 table is exercised as well. Isolated database and
 * rolled-back-free writes on purpose, so the other tests' id expectations stay untouched.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:bookingseats;DB_CLOSE_DELAY=-1")
class BookingSeatControllerTest {

    private static final Instant FIXED_INSTANT = Instant.parse("2026-01-01T10:15:30Z");
    private static final String CUSTOMER_ID = "X-Customer-Id";
    private static final String CUSTOMER_NAME = "X-Customer-Name";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private BookingSeatRepository bookingSeatRepository;

    @MockitoBean
    private EventServiceClient eventServiceClient;

    @MockitoBean
    private java.time.Clock clock;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        when(clock.instant()).thenReturn(FIXED_INSTANT);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }

    /**
     * Positive case (req 4.4/4.5): a seat request stores one row per seat and is answered with the
     * seat list, the hold reference, the seat count as tickets and the hold total as amount.
     */
    @Test
    void createBooking_withSeats_storesSeatsAndReturnsThemWithHoldReference() throws Exception {
        when(eventServiceClient.holdSeats(11L, List.of(101L, 102L))).thenReturn(new SeatHoldResponse(
                "hold-5f2b",
                List.of(new SeatHoldSeatResponse(101L, "Parterre", "A", 1, new BigDecimal("40.00"), "HELD"),
                        new SeatHoldSeatResponse(102L, "Parterre", "A", 2, new BigDecimal("45.00"), "HELD")),
                new BigDecimal("85.00")));

        MvcResult result = mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .header(CUSTOMER_NAME, "Jane")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "eventId": 11,
                                    "seats": [101, 102]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.eventId").value(11))
                .andExpect(jsonPath("$.tickets").value(2))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.amount").value(closeTo(85.00, 0.001)))
                .andExpect(jsonPath("$.holdReference").value("hold-5f2b"))
                .andExpect(jsonPath("$.seats.length()").value(2))
                .andExpect(jsonPath("$.seats[0].seatId").value(101))
                .andExpect(jsonPath("$.seats[0].sectorName").value("Parterre"))
                .andExpect(jsonPath("$.seats[0].row").value("A"))
                .andExpect(jsonPath("$.seats[0].number").value(1))
                .andExpect(jsonPath("$.seats[0].price").value(closeTo(40.00, 0.001)))
                .andExpect(jsonPath("$.seats[1].seatId").value(102))
                .andExpect(jsonPath("$.seats[1].price").value(closeTo(45.00, 0.001)))
                .andReturn();

        long bookingId = bookingIdOf(result);
        List<BookingSeat> stored = bookingSeatRepository.findByBookingIdOrderByIdAsc(bookingId);
        assertThat(stored).extracting(BookingSeat::getSeatId).containsExactly(101L, 102L);
        assertThat(stored).allSatisfy(seat -> {
            assertThat(seat.getHoldReference()).isEqualTo("hold-5f2b");
            assertThat(seat.getSectorName()).isEqualTo("Parterre");
            assertThat(seat.getRowLabel()).isEqualTo("A");
        });
        assertThat(stored.get(0).getNumber()).isEqualTo(1);
        assertThat(stored.get(0).getPrice()).isEqualByComparingTo("40.00");
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getTickets()).isEqualTo(2);

        verify(eventServiceClient).holdSeats(11L, List.of(101L, 102L));
        verify(eventServiceClient, never()).reserveTickets(anyLong(), anyInt());
    }

    /**
     * Positive case (req 4.5): reading a single booking and the customer's list both report the
     * booked seats again, not only the create response.
     */
    @Test
    void getBooking_andList_ofSeatBooking_returnTheStoredSeats() throws Exception {
        when(eventServiceClient.holdSeats(12L, List.of(201L))).thenReturn(new SeatHoldResponse(
                "hold-77",
                List.of(new SeatHoldSeatResponse(201L, "Tribune", "C", 7, new BigDecimal("30.00"), "HELD")),
                new BigDecimal("30.00")));

        MvcResult result = mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 21)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "eventId": 12,
                                    "seats": [201]
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        long bookingId = bookingIdOf(result);

        mockMvc.perform(get("/api/bookings/" + bookingId)
                        .header(CUSTOMER_ID, 21)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.holdReference").value("hold-77"))
                .andExpect(jsonPath("$.seats.length()").value(1))
                .andExpect(jsonPath("$.seats[0].seatId").value(201))
                .andExpect(jsonPath("$.seats[0].sectorName").value("Tribune"))
                .andExpect(jsonPath("$.seats[0].row").value("C"))
                .andExpect(jsonPath("$.seats[0].number").value(7));

        mockMvc.perform(get("/api/bookings")
                        .header(CUSTOMER_ID, 21))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(bookingId))
                .andExpect(jsonPath("$[0].holdReference").value("hold-77"))
                .andExpect(jsonPath("$[0].seats[0].seatId").value(201));
    }

    /**
     * Assumption 5: a legacy request that only names a ticket count still works, stores no seat
     * rows and answers with an empty seat list and no hold reference.
     */
    @Test
    void createBooking_withTicketsOnly_staysWithoutSeatsAndHoldReference() throws Exception {
        when(eventServiceClient.getEvent(13L))
                .thenReturn(new EventDetails(13L, "Rock Concert", new BigDecimal("25.00")));

        MvcResult result = mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 22)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "eventId": 13,
                                    "tickets": 3
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tickets").value(3))
                .andExpect(jsonPath("$.amount").value(closeTo(75.00, 0.001)))
                .andExpect(jsonPath("$.seats").isArray())
                .andExpect(jsonPath("$.seats.length()").value(0))
                .andExpect(jsonPath("$.holdReference").doesNotExist())
                .andReturn();

        long bookingId = bookingIdOf(result);
        assertThat(bookingSeatRepository.findByBookingIdOrderByIdAsc(bookingId)).isEmpty();
        verify(eventServiceClient).reserveTickets(13L, 3);
        verify(eventServiceClient, never()).holdSeats(anyLong(), anyList());
    }

    /**
     * Negative case: event-service refuses the hold because one seat is taken - the caller gets the
     * 409 and neither a booking nor a seat row is stored.
     */
    @Test
    void createBooking_seatHoldRejected_returns409AndStoresNothing() throws Exception {
        when(eventServiceClient.holdSeats(14L, List.of(301L, 302L)))
                .thenThrow(new NotEnoughTicketsException("Requested seats are no longer available"));
        long bookingsBefore = bookingRepository.count();
        long seatsBefore = bookingSeatRepository.count();

        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 23)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "eventId": 14,
                                    "seats": [301, 302]
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail").value("Requested seats are no longer available"));

        assertThat(bookingRepository.count()).isEqualTo(bookingsBefore);
        assertThat(bookingSeatRepository.count()).isEqualTo(seatsBefore);
    }

    private long bookingIdOf(MvcResult result) throws Exception {
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }
}
