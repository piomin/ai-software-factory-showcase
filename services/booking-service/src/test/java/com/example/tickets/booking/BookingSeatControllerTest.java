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
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
    private static final String CARD_PAYMENT_BODY = """
            {
                "cardNumber": "4111111111111234",
                "holderName": "Jane Doe",
                "expiry": "12/28",
                "cvv": "123"
            }
            """;
    private static final String DECLINED_PAYMENT_BODY = """
            {
                "cardNumber": "4000000000000002",
                "holderName": "Jane Doe",
                "expiry": "12/28",
                "cvv": "123"
            }
            """;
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
     * Negative case (req 4.2, 6.4): event-service refuses the hold because two seats are taken - the
     * caller gets the 409 with exactly those seats in the body, and neither a booking nor a seat row
     * is stored because the hold is the first thing the create flow does.
     */
    @Test
    void createBooking_seatHoldRejected_returns409ListingUnavailableSeatsAndStoresNothing() throws Exception {
        when(eventServiceClient.holdSeats(14L, List.of(301L, 302L))).thenThrow(new SeatsUnavailableException(
                List.of(new UnavailableSeat(301L, "Parterre", "A", 5, "SOLD"),
                        new UnavailableSeat(302L, "Tribune", "B", 3, "HELD"))));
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
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Seats unavailable"))
                .andExpect(jsonPath("$.detail").value(containsString("seat 301")))
                .andExpect(jsonPath("$.unavailableSeats.length()").value(2))
                .andExpect(jsonPath("$.unavailableSeats[0].id").value(301))
                .andExpect(jsonPath("$.unavailableSeats[0].sectorName").value("Parterre"))
                .andExpect(jsonPath("$.unavailableSeats[0].row").value("A"))
                .andExpect(jsonPath("$.unavailableSeats[0].number").value(5))
                .andExpect(jsonPath("$.unavailableSeats[0].status").value("SOLD"))
                .andExpect(jsonPath("$.unavailableSeats[1].id").value(302))
                .andExpect(jsonPath("$.unavailableSeats[1].status").value("HELD"));

        assertThat(bookingRepository.count()).isEqualTo(bookingsBefore);
        assertThat(bookingSeatRepository.count()).isEqualTo(seatsBefore);
        verify(eventServiceClient, never()).reserveTickets(anyLong(), anyInt());
    }

    /**
     * Positive case (req 5.3): paying for a seat reservation sells exactly the seats held under its
     * hold reference and confirms the booking.
     */
    @Test
    void pay_seatBooking_sellsTheHeldSeatsAndConfirms() throws Exception {
        long bookingId = createSeatBooking(15L, 24, "hold-9f", List.of(
                new SeatHoldSeatResponse(401L, "Parterre", "A", 1, new BigDecimal("55.00"), "HELD")));

        mockMvc.perform(post("/api/bookings/" + bookingId + "/payments")
                        .header(CUSTOMER_ID, 24)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CARD_PAYMENT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"));

        verify(eventServiceClient).sellSeats(15L, "hold-9f");
        verify(eventServiceClient, never()).releaseSeats(anyLong(), anyString());
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.CONFIRMED);
    }

    /**
     * Negative case (req 4.4): a declined card does not sell the seats and does not release them
     * either - they stay held until the customer cancels or the payment window expires.
     */
    @Test
    void pay_seatBookingWithDeclinedCard_leavesSeatsHeld() throws Exception {
        long bookingId = createSeatBooking(16L, 25, "hold-8d", List.of(
                new SeatHoldSeatResponse(411L, "Parterre", "B", 2, new BigDecimal("55.00"), "HELD")));

        mockMvc.perform(post("/api/bookings/" + bookingId + "/payments")
                        .header(CUSTOMER_ID, 25)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(DECLINED_PAYMENT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"));

        verify(eventServiceClient, never()).sellSeats(anyLong(), anyString());
        verify(eventServiceClient, never()).releaseSeats(anyLong(), anyString());
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus())
                .isEqualTo(Booking.Status.PENDING_PAYMENT);
    }

    /**
     * Positive case (req 5.2): cancelling a pending seat reservation releases its seat hold once,
     * not the ticket counter.
     */
    @Test
    void cancel_pendingSeatBooking_releasesTheSeatHoldOnce() throws Exception {
        long bookingId = createSeatBooking(17L, 26, "hold-2c", List.of(
                new SeatHoldSeatResponse(421L, "Tribune", "C", 4, new BigDecimal("35.00"), "HELD"),
                new SeatHoldSeatResponse(422L, "Tribune", "C", 5, new BigDecimal("35.00"), "HELD")));

        mockMvc.perform(post("/api/bookings/" + bookingId + "/cancel")
                        .header(CUSTOMER_ID, 26)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        verify(eventServiceClient, times(1)).releaseSeats(17L, "hold-2c");
        verify(eventServiceClient, never()).releaseTickets(anyLong(), anyInt());
    }

    /**
     * Positive case (req 5.2): cancelling a paid seat reservation refunds it and releases the same
     * hold the seats were sold from, still by hold reference and still only once.
     */
    @Test
    void cancel_confirmedSeatBooking_refundsAndReleasesTheSeatHoldOnce() throws Exception {
        long bookingId = createSeatBooking(18L, 27, "hold-1a", List.of(
                new SeatHoldSeatResponse(431L, "Parterre", "D", 9, new BigDecimal("70.00"), "HELD")));

        mockMvc.perform(post("/api/bookings/" + bookingId + "/payments")
                        .header(CUSTOMER_ID, 27)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CARD_PAYMENT_BODY))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/bookings/" + bookingId + "/cancel")
                        .header(CUSTOMER_ID, 27)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        verify(eventServiceClient).sellSeats(18L, "hold-1a");
        verify(eventServiceClient, times(1)).releaseSeats(18L, "hold-1a");
        verify(eventServiceClient, never()).releaseTickets(anyLong(), anyInt());
    }

    /** Holds two-ish seats through the API and returns the created booking id. */
    private long createSeatBooking(long eventId, long customerId, String holdId,
                                   List<SeatHoldSeatResponse> seats) throws Exception {
        BigDecimal total = seats.stream().map(SeatHoldSeatResponse::price)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        when(eventServiceClient.holdSeats(eq(eventId), anyList()))
                .thenReturn(new SeatHoldResponse(holdId, seats, total));

        MvcResult result = mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, customerId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "eventId": %d,
                                    "seats": [%s]
                                }
                                """.formatted(eventId, seats.stream()
                                .map(seat -> String.valueOf(seat.id()))
                                .collect(Collectors.joining(", ")))))
                .andExpect(status().isCreated())
                .andReturn();
        return bookingIdOf(result);
    }

    private long bookingIdOf(MvcResult result) throws Exception {
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }
}
