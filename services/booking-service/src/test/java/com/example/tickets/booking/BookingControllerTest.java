package com.example.tickets.booking;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.matchesRegex;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class BookingControllerTest {

    private static final Instant FIXED_INSTANT = Instant.parse("2026-01-01T10:15:30Z");
    private static final String FIXED_CREATED_AT = "2026-01-01T10:15:30";
    private static final String FIXED_EXPIRES_AT = "2026-01-01T10:30:30";
    private static final String CUSTOMER_ID = "X-Customer-Id";
    private static final String CUSTOMER_NAME = "X-Customer-Name";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private BookingRepository bookingRepository;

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

    private void stubEvent(long eventId, String name, String price) {
        when(eventServiceClient.getEvent(eventId))
                .thenReturn(new EventDetails(eventId, name, new BigDecimal(price)));
    }

    @Test
    void createBooking_validRequest_returns201WithPendingPaymentAndAmount() throws Exception {
        stubEvent(1L, "Rock Concert", "49.90");
        String requestBody = """
                {
                    "eventId": 1,
                    "tickets": 2
                }
                """;
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .header(CUSTOMER_NAME, "Jane")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", matchesRegex("/api/bookings/\\d+")))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.eventId").value(1))
                .andExpect(jsonPath("$.customerId").value(7))
                .andExpect(jsonPath("$.customerName").value("Jane"))
                .andExpect(jsonPath("$.tickets").value(2))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.amount").value(closeTo(99.80, 0.001)))
                .andExpect(jsonPath("$.expiresAt").value(FIXED_EXPIRES_AT));
        verify(eventServiceClient).getEvent(1L);
    }

    /**
     * Positive ownership case (req 4.1): the persisted row carries the customer id and the display
     * name from the identity headers, not from the body.
     */
    @Test
    void createBooking_storesOwnerFromIdentityHeaders() throws Exception {
        stubEvent(2L, "Rock Concert", "10.00");
        MvcResult result = mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .header(CUSTOMER_NAME, "Jane Doe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "eventId": 2,
                                    "tickets": 1
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();

        long id = ((Number) JsonPath.read(
                result.getResponse().getContentAsString(), "$.id")).longValue();

        Booking stored = bookingRepository.findById(id).orElseThrow();
        assertThat(stored.getCustomerId()).isEqualTo(7L);
        assertThat(stored.getCustomerName()).isEqualTo("Jane Doe");
    }

    /**
     * Negative case (req 4.1): a customerName in the body is not part of the contract anymore and
     * is ignored - the stored name comes from the X-Customer-Name header.
     */
    @Test
    void createBooking_bodyCustomerName_isIgnoredInFavourOfHeader() throws Exception {
        stubEvent(3L, "Jazz Night", "10.00");
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 8)
                        .header(CUSTOMER_NAME, "Real Name")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "eventId": 3,
                                    "customerName": "Impostor",
                                    "tickets": 1
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerName").value("Real Name"))
                .andExpect(jsonPath("$.customerId").value(8));
    }

    @Test
    void createBooking_missingCustomerIdHeader_returns401() throws Exception {
        long bookingsBefore = bookingRepository.count();
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_NAME, "Jane")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "eventId": 1,
                                    "tickets": 2
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.detail").value("Missing required header: X-Customer-Id"));
        assertThat(bookingRepository.count()).isEqualTo(bookingsBefore);
    }

    @Test
    void createBooking_reservesTicketsOnEventService() throws Exception {
        stubEvent(7L, "Jazz Night", "20.00");
        String requestBody = """
                {
                    "eventId": 7,
                    "tickets": 3
                }
                """;
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isCreated());
        verify(eventServiceClient).reserveTickets(7L, 3);
    }

    @Test
    void createBooking_eventNotFound_returns404AndSavesNothing() throws Exception {
        when(eventServiceClient.getEvent(99L)).thenThrow(new EventNotFoundException(99L));
        long bookingsBefore = bookingRepository.count();
        String requestBody = """
                {
                    "eventId": 99,
                    "tickets": 2
                }
                """;
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andExpect(jsonPath("$.detail").value("Event not found: 99"));
        assertThat(bookingRepository.count()).isEqualTo(bookingsBefore);
    }

    @Test
    void createBooking_eventServiceUnavailable_returns503AndSavesNothing() throws Exception {
        when(eventServiceClient.getEvent(98L))
                .thenThrow(new ServiceUnavailableException("Event service is unavailable"));
        long bookingsBefore = bookingRepository.count();
        String requestBody = """
                {
                    "eventId": 98,
                    "tickets": 2
                }
                """;
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Service Unavailable"));
        assertThat(bookingRepository.count()).isEqualTo(bookingsBefore);
    }

    @Test
    void createAndGetMapping_validBooking_returns200() throws Exception {
        stubEvent(1L, "Rock Concert", "49.90");
        String createRequestBody = """
                {
                    "eventId": 1,
                    "tickets": 2
                }
                """;
        MvcResult result = mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 9)
                        .header(CUSTOMER_NAME, "Test User")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequestBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.eventId").value(1))
                .andExpect(jsonPath("$.customerId").value(9))
                .andExpect(jsonPath("$.customerName").value("Test User"))
                .andExpect(jsonPath("$.tickets").value(2))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.amount").value(closeTo(99.80, 0.001)))
                .andExpect(jsonPath("$.expiresAt").value(FIXED_EXPIRES_AT))
                .andReturn();

        long id = ((Number) JsonPath.read(
                result.getResponse().getContentAsString(), "$.id")).longValue();

        mockMvc.perform(get("/api/bookings/" + id)
                        .header(CUSTOMER_ID, 9)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.eventId").value(1))
                .andExpect(jsonPath("$.customerId").value(9))
                .andExpect(jsonPath("$.customerName").value("Test User"))
                .andExpect(jsonPath("$.tickets").value(2))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.amount").value(closeTo(99.80, 0.001)))
                .andExpect(jsonPath("$.expiresAt").value(FIXED_EXPIRES_AT));
    }

    /**
     * Negative case (issue #142): a booking written before ownership existed (customer id NULL)
     * has no owner, so nobody can read it - the answer is the same 404 as for an unknown id.
     */
    @Test
    void getBooking_legacyConfirmedWithoutOwner_returns404ForEveryone() throws Exception {
        Booking legacy = bookingRepository.save(
                new Booking(null, 42L, "Legacy User", 5, Booking.Status.CONFIRMED));

        mockMvc.perform(get("/api/bookings/" + legacy.getId())
                        .header(CUSTOMER_ID, 77)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Booking Not Found"))
                .andExpect(jsonPath("$.detail").value("Booking not found for id: " + legacy.getId()));
    }

    @Test
    void getBooking_notFound_returns404() throws Exception {
        mockMvc.perform(get("/api/bookings/999")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Booking Not Found"))
                .andExpect(jsonPath("$.detail").value("Booking not found for id: 999"));
    }

    /**
     * Negative case (req 3.4, issue #142): a booking owned by another customer is answered with
     * the very same 404 Problem Details an unknown id produces - title, status and the id-only
     * detail format are identical, so the existence of the row is not leaked.
     */
    @Test
    void getBooking_otherCustomer_returns404IdenticalToUnknownId() throws Exception {
        Booking owned = saveOwnedBooking(40L, "Owner", LocalDateTime.of(2026, 1, 1, 9, 0));

        MvcResult foreign = mockMvc.perform(get("/api/bookings/" + owned.getId())
                        .header(CUSTOMER_ID, 41)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andReturn();
        MvcResult unknown = mockMvc.perform(get("/api/bookings/876543")
                        .header(CUSTOMER_ID, 41)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andReturn();

        var foreignBody = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(foreign.getResponse().getContentAsString());
        var unknownBody = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(unknown.getResponse().getContentAsString());
        assertThat(foreignBody.path("title").asText()).isEqualTo(unknownBody.path("title").asText());
        assertThat(foreignBody.path("status").asInt()).isEqualTo(unknownBody.path("status").asInt());
        assertThat(foreignBody.path("detail").asText())
                .isEqualTo("Booking not found for id: " + owned.getId())
                .isEqualTo(unknownBody.path("detail").asText().replace("876543", String.valueOf(owned.getId())));
    }

    @Test
    void getBooking_missingCustomerIdHeader_returns401() throws Exception {
        Booking owned = saveOwnedBooking(44L, "Owner", LocalDateTime.of(2026, 1, 1, 9, 0));
        mockMvc.perform(get("/api/bookings/" + owned.getId())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.detail").value("Missing required header: X-Customer-Id"));
    }

    /**
     * Positive ownership case (req 4.2): the caller sees exactly their own bookings, newest first.
     */
    @Test
    void listMyBookings_returnsOnlyCallersBookingsNewestFirst() throws Exception {
        Booking older = saveOwnedBooking(30L, "Older", LocalDateTime.of(2026, 1, 1, 9, 0));
        Booking newest = saveOwnedBooking(30L, "Newest", LocalDateTime.of(2026, 1, 3, 9, 0));
        Booking middle = saveOwnedBooking(30L, "Middle", LocalDateTime.of(2026, 1, 2, 9, 0));
        saveOwnedBooking(31L, "Other customer", LocalDateTime.of(2026, 1, 4, 9, 0));

        mockMvc.perform(get("/api/bookings")
                        .header(CUSTOMER_ID, 30))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value(newest.getId()))
                .andExpect(jsonPath("$[0].customerId").value(30))
                .andExpect(jsonPath("$[0].customerName").value("Newest"))
                .andExpect(jsonPath("$[1].id").value(middle.getId()))
                .andExpect(jsonPath("$[1].customerId").value(30))
                .andExpect(jsonPath("$[2].id").value(older.getId()))
                .andExpect(jsonPath("$[2].customerId").value(30));
    }

    /**
     * Negative case (req 4.2): a booking created before ownership existed (customer id NULL) is
     * absent from every customer's list.
     */
    @Test
    void listMyBookings_legacyBookingWithoutOwner_isAbsent() throws Exception {
        Booking legacy = bookingRepository.save(
                new Booking(null, 43L, "Legacy User", 1, Booking.Status.CONFIRMED,
                        new BigDecimal("10.00"), LocalDateTime.of(2025, 12, 31, 23, 0), null));

        MvcResult result = mockMvc.perform(get("/api/bookings")
                        .header(CUSTOMER_ID, 32))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andReturn();

        List<Number> listedIds = JsonPath.read(
                result.getResponse().getContentAsString(), "$[*].id");
        assertThat(listedIds).extracting(Number::longValue).doesNotContain(legacy.getId());
    }

    @Test
    void listMyBookings_missingCustomerIdHeader_returns401() throws Exception {
        mockMvc.perform(get("/api/bookings"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"));
    }

    private Booking saveOwnedBooking(long customerId, String name, LocalDateTime createdAt) {
        Booking booking = new Booking(null, 5L, name, 1, Booking.Status.CONFIRMED,
                new BigDecimal("10.00"), createdAt, null);
        booking.setCustomerId(customerId);
        return bookingRepository.save(booking);
    }

    @Test
    void createBooking_ticketsBelowMin_returns400() throws Exception {
        String requestBody = """
                {
                    "eventId": 1,
                    "tickets": 0
                }
                """;
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createBooking_ticketsAboveMax_returns400() throws Exception {
        String requestBody = """
                {
                    "eventId": 1,
                    "tickets": 11
                }
                """;
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createBooking_missingTickets_returns400() throws Exception {
        String requestBody = """
                {
                    "eventId": 1
                }
                """;
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createBooking_invalidRequest_returns400() throws Exception {
        String requestBody = """
                {
                    "eventId": 1,
                    "tickets": 15
                }
                """;
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createBooking_missingEventId_returns400() throws Exception {
        String requestBody = """
                {
                    "tickets": 2
                }
                """;
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createBooking_malformedJson_returns400() throws Exception {
        String requestBody = """
                {
                    "eventId": 1,
                    "tickets": 2,
                }
                """;
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createBooking_noBody_returns400() throws Exception {
        mockMvc.perform(post("/api/bookings")
                        .header(CUSTOMER_ID, 7)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }

    /**
     * The identity header parameter is declared after the path variable, so a malformed id still
     * fails conversion with 400 even when the caller also forgot the header (issue #142).
     */
    @Test
    void getBooking_nonNumericId_returns400() throws Exception {
        mockMvc.perform(get("/api/bookings/abc")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }
}
