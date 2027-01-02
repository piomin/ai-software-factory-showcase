package com.example.tickets.event;

import com.jayway.jsonpath.JsonPath;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Slice test of the OpenAPI contract of event-service. Springdoc is not part of the
 * {@code @WebMvcTest} auto-configuration set, so its configuration is imported explicitly.
 */
@WebMvcTest({EventController.class, EventManagementController.class, SeatController.class,
        InternalEventController.class})
@Import({OpenApiConfiguration.class, IdentityConfiguration.class, TimeConfiguration.class})
@ImportAutoConfiguration({SpringDocConfigProperties.class, SpringDocConfiguration.class,
        SpringDocSpecPropertiesConfiguration.class, SpringDocWebMvcConfiguration.class})
class OpenApiDocsEndpointTest {

    private static final String CREATE_EVENT = "$.paths['/api/events'].post";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventRepository eventRepository;

    @MockitoBean
    private SectorRepository sectorRepository;

    @MockitoBean
    private SeatRepository seatRepository;

    @MockitoBean
    private SeatHoldService seatHoldService;

    @MockitoBean
    private EventAvailabilityService availabilityService;

    @MockitoBean
    private EventService eventService;

    @MockitoBean
    private EventCancellationService cancellationService;

    @MockitoBean
    private TicketCountService ticketCountService;

    @Test
    void apiDocs_returnsOpenApiDocumentOfEventPaths() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("\"openapi\"");
        assertThat(body).contains("\"title\":\"Event Service API\"");
        assertThat(body).contains("\"version\":\"1.7.0\"");
        assertThat(body).contains("/api/events");
        assertThat(body).contains("/api/events/{id}");
        assertThat(body).contains("/internal/events/{id}/reservations");
        assertThat(body).contains("/internal/events/{id}/ticket-release");
        assertThat(body).contains("/api/events/{id}/publish");
        assertThat(body).contains("/api/events/{id}/cancel");
        // #239: the inter-service calls left the gateway-reachable /api/events namespace.
        assertThat(body).doesNotContain("/api/events/{id}/reservations");
        assertThat(body).doesNotContain("/api/events/{id}/ticket-release");
    }

    @Test
    void apiDocs_describesThePublicEventRepresentation() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("\"city\"");
        assertThat(body).contains("\"description\"");
        assertThat(body).contains("\"enum\":[\"DRAFT\",\"PUBLISHED\",\"CANCELLED\",\"FINISHED\"]");
    }

    @Test
    void apiDocs_documentsThePublicFilteringAndTheNotReservableResponse() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("only PUBLISHED and FINISHED rows are returned");
        assertThat(body).contains("same 404 Problem Detail as an unknown id");
        assertThat(body).contains("\"415\"");
        assertThat(body).contains("Event is not reservable");
    }

    @Test
    void apiDocs_listsSeatMapPathAndSchema() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("/api/events/{id}/seats");
        assertThat(body).contains("SeatMapResponse");
        assertThat(body).contains("SeatMapSectorResponse");
        assertThat(body).contains("SeatMapSeatResponse");
    }

    @Test
    void apiDocs_documentsCreateEventOperationWithIdentityHeaders() throws Exception {
        String body = apiDocs();

        assertThat((Object) JsonPath.read(body, CREATE_EVENT)).isNotNull();
        assertThat(schemaRefOfCreateEventBody(body)).contains("EventCreateRequest");

        assertThat(headerParameter(body, "X-User-Id")).isPresent().get().satisfies(parameter -> {
            assertThat(parameter.get("in")).isEqualTo("header");
            assertThat(parameter.get("required")).isEqualTo(true);
        });
        assertThat(headerParameter(body, "X-User-Role")).isPresent().get()
                .satisfies(parameter -> assertThat(parameter.get("in")).isEqualTo("header"));
    }

    @Test
    void apiDocs_documentsCreateEventResponsesIncludingProblemDetails() throws Exception {
        String body = apiDocs();

        assertThat((Object) JsonPath.read(body, CREATE_EVENT + ".responses['201']")).isNotNull();
        assertThat(body).contains("EventManagementResponse");
        for (String code : List.of("400", "401", "403")) {
            Map<String, Object> response = JsonPath.read(body, CREATE_EVENT + ".responses['" + code + "']");
            assertThat(response).as("response %s of POST /api/events", code).isNotNull();
            assertThat(String.valueOf(response.get("content"))).as("problem+json body of %s", code)
                    .contains("application/problem+json");
        }
    }

    @Test
    void apiDocs_listsSeatHoldEndpointsWithSchemas() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("/internal/events/{eventId}/seat-hold");
        assertThat(body).contains("/internal/events/{eventId}/seat-holds/{holdId}/release");
        assertThat(body).contains("/internal/events/{eventId}/seat-holds/{holdId}/sell");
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
        // #239: seat writes are internal now; the contract must not list them under /api/events.
        assertThat(body).doesNotContain("/api/events/{eventId}/seat-hold");
    }

    private static Optional<Map<String, Object>> headerParameter(String body, String name) {
        List<Map<String, Object>> parameters =
                JsonPath.read(body, CREATE_EVENT + ".parameters[?(@.name == '" + name + "')]");
        return parameters.stream().findFirst();
    }

    private static String schemaRefOfCreateEventBody(String body) {
        Object ref = JsonPath.read(body, CREATE_EVENT + ".requestBody.content['application/json'].schema.$ref");
        return String.valueOf(ref);
    }

    private String apiDocs() throws Exception {
        return mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
