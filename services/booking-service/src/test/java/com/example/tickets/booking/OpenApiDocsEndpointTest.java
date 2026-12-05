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
        // The internal cancellation endpoint is an addition, not a breaking change (req 5.2-5.5).
        assertThat(body).contains("\"version\":\"1.0.0\"");
        assertThat(body).contains("/api/bookings");
        assertThat(body).contains("/api/bookings/{id}");
        assertThat(body).contains("/api/bookings/{id}/cancel");
        assertThat(body).contains("/api/bookings/{id}/payments");
        assertThat(body).contains("/internal/reservations/cancel-event/{eventId}");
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

    private String apiDocs() throws Exception {
        return mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
