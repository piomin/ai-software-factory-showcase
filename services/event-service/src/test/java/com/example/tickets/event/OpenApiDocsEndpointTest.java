package com.example.tickets.event;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Slice test of the OpenAPI contract of event-service. Springdoc is not part of the
 * {@code @WebMvcTest} auto-configuration set, so its configuration is imported explicitly.
 */
@WebMvcTest({EventController.class, SeatController.class})
@Import(OpenApiConfiguration.class)
@ImportAutoConfiguration({SpringDocConfigProperties.class, SpringDocConfiguration.class,
        SpringDocSpecPropertiesConfiguration.class, SpringDocWebMvcConfiguration.class})
class OpenApiDocsEndpointTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventRepository eventRepository;

    @MockitoBean
    private SeatHoldService seatHoldService;

    @Test
    void apiDocs_returnsOpenApiDocumentOfEventPaths() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("\"openapi\"");
        assertThat(body).contains("\"title\":\"Event Service API\"");
        assertThat(body).contains("\"version\":\"1.0.0\"");
        assertThat(body).contains("/api/events");
        assertThat(body).contains("/api/events/{id}");
        assertThat(body).contains("/api/events/{id}/reservations");
        assertThat(body).contains("/api/events/{id}/ticket-release");
    }

    @Test
    void apiDocs_listsSeatHoldEndpointsWithSchemas() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("/api/events/{eventId}/seat-hold");
        assertThat(body).contains("/api/events/{eventId}/seat-holds/{holdId}/release");
        assertThat(body).contains("/api/events/{eventId}/seat-holds/{holdId}/sell");
        assertThat(body).contains("\"SeatHoldRequest\"");
        assertThat(body).contains("\"SeatHoldResponse\"");
        assertThat(body).contains("\"SeatHoldSeatResponse\"");
        assertThat(body).contains("\"holdId\"");
        assertThat(body).contains("\"totalAmount\"");
        assertThat(body).contains("\"seats\"");
    }

    @Test
    void apiDocs_doesNotListUndocumentedPaths() throws Exception {
        String body = apiDocs();

        assertThat(body).doesNotContain("/api/events/{id}/seating-plan");
        assertThat(body).doesNotContain("/api/bookings");
    }

    private String apiDocs() throws Exception {
        return mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
