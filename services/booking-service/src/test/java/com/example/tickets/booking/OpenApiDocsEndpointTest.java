package com.example.tickets.booking;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.configuration.SpringDocSpecPropertiesConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;

import java.nio.charset.StandardCharsets;
import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Slice test of the OpenAPI contract of booking-service. Springdoc is not part of the
 * {@code @WebMvcTest} auto-configuration set, so its configuration is imported explicitly.
 */
@WebMvcTest({BookingController.class, PaymentController.class, EventCancellationController.class})
@Import(OpenApiConfiguration.class)
@ImportAutoConfiguration({SpringDocConfigProperties.class, SpringDocConfiguration.class,
        SpringDocSpecPropertiesConfiguration.class, SpringDocWebMvcConfiguration.class})
class OpenApiDocsEndpointTest {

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
    private PaymentService paymentService;

    @MockitoBean
    private EventCancellationService eventCancellationService;

    @MockitoBean
    private Clock clock;

    @Test
    void apiDocs_returnsOpenApiDocumentOfBookingPaths() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("\"openapi\"");
        assertThat(body).contains("\"title\":\"Booking Service API\"");
        // 1.1.0: ownership headers on create/list (#135); 1.2.0: owner-only 404 rule on the id
        // endpoints (#142); 1.3.0: booked seats and hold reference on bookings (#150); 1.4.0: the
        // 409 of a refused seat hold names the unavailable seats (#156); 1.5.0: the organizer
        // ticket list with VOID-excluding counters and code-free rows (#251).
        assertThat(body).contains("\"version\":\"1.5.0\"");
        assertThat(body).contains("/api/bookings");
        assertThat(body).contains("/api/bookings/{id}");
        assertThat(body).contains("/api/bookings/{id}/cancel");
        assertThat(body).contains("/api/bookings/{id}/payments");
        assertThat(body).contains("/internal/reservations/cancel-event/{eventId}");
    }

    /**
     * The contract must document the identity headers the gateway injects and the new response
     * field, and must no longer ask the client for a customerName in the create request (req 4.1).
     */
    @Test
    void apiDocs_documentsCustomerHeadersAndOwnerlessRequest() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("\"X-Customer-Id\"");
        assertThat(body).contains("\"X-Customer-Name\"");
        assertThat(body).contains("\"customerId\"");
        assertThat(schemaOf(body, "BookingRequest")).doesNotContain("\"customerName\"");
    }

    /**
     * The contract must document the owner rule of issue #142: reading, cancelling or paying a
     * booking of another customer is answered with the same 404 as an unknown id, and the identity
     * header is part of every one of these endpoints.
     */
    @Test
    void apiDocs_documentsOwnerOnly404RuleOnIdEndpoints() throws Exception {
        String body = apiDocs();

        assertThat(operation(body, "/api/bookings/{id}", "get").toString())
                .contains("404").contains("X-Customer-Id");
        assertThat(operation(body, "/api/bookings/{id}", "get").toString())
                .contains("owned by another customer");
        assertThat(operation(body, "/api/bookings/{id}/cancel", "post").toString())
                .contains("404").contains("owned by another customer");
        assertThat(operation(body, "/api/bookings/{id}/payments", "post").toString())
                .contains("404").contains("owned by another customer");
        assertThat(operation(body, "/api/bookings/{id}/payments", "get").toString())
                .contains("404").contains("owned by another customer");
    }

    /**
     * The contract must show what a seat booking looks like (#150, req 4.4/4.5): the booked seats
     * with their sector, row, number and price, the hold reference behind them, and a create
     * request in which neither tickets nor seats is required on its own - the service insists that
     * exactly one of them is present and answers 400 otherwise.
     */
    @Test
    void apiDocs_documentsBookedSeatsAndHoldReference() throws Exception {
        String body = apiDocs();

        assertThat(schemaOf(body, "SeatResponse"))
                .contains("\"seatId\"").contains("\"sectorName\"").contains("\"row\"")
                .contains("\"number\"").contains("\"price\"");
        assertThat(schemaOf(body, "BookingResponse"))
                .contains("\"seats\"").contains("\"holdReference\"");
        assertThat(requiredOf(body, "BookingRequest")).doesNotContain("tickets").doesNotContain("seats");
        assertThat(operation(body, "/api/bookings", "post").toString()).contains("400");
    }

    /**
     * The contract must tell the frontend where the refused seats of a seat booking appear (#156,
     * req 4.2/6.4): a 409 whose Problem Details carry them under {@code unavailableSeats}.
     */
    @Test
    void apiDocs_documentsUnavailableSeatsOnThe409OfASeatBooking() throws Exception {
        String body = apiDocs();

        assertThat(operation(body, "/api/bookings", "post").toString())
                .contains("409")
                .contains("unavailableSeats");
    }

    /** Raw JSON of one path+method operation, empty string when it is not in the document. */
    private com.fasterxml.jackson.databind.JsonNode operation(
            String body, String path, String method) throws Exception {
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(body)
                .path("paths").path(path).path(method);
    }

    @Test
    void apiDocs_documentsInternalCancellationResponse() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("\"EventCancellationSummary\"");
        assertThat(body).contains("\"eventId\"");
        assertThat(body).contains("\"cancelledPending\"");
        assertThat(body).contains("\"refunded\"");
        assertThat(body).contains("\"skippedExpired\"");
        assertThat(body).contains("\"alreadyCancelled\"");
        assertThat(body).contains("\"complete\"");
    }

    @Test
    void apiDocs_doesNotListUndocumentedPaths() throws Exception {
        String body = apiDocs();

        assertThat(body).doesNotContain("/api/bookings/{id}/refund");
        assertThat(body).doesNotContain("/api/events");
    }

    /** Names a request schema requires; both seats and tickets must stay optional (issue #150). */
    private java.util.List<String> requiredOf(String body, String schemaName) throws Exception {
        java.util.List<String> required = new java.util.ArrayList<>();
        new com.fasterxml.jackson.databind.ObjectMapper().readTree(body)
                .path("components").path("schemas").path(schemaName).path("required")
                .forEach(node -> required.add(node.asText()));
        return required;
    }

    private String apiDocs() throws Exception {
        return mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** Raw JSON of one component schema, empty string when the schema is not in the document. */
    private String schemaOf(String body, String schemaName) throws Exception {
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(body)
                .path("components").path("schemas").path(schemaName).toString();
    }
}
