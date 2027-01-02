package com.example.tickets.event;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=none")
class OpenApiContractTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private EventRepository eventRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @Test
    void apiDocs_returnsOpenApiDocumentListingEventPaths() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("\"openapi\"");
        assertThat(body).contains("/api/events");
    }

    @Test
    void apiDocs_describesPublicEventFieldsAndTheNotReservableResponse() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("\"city\"");
        assertThat(body).contains("\"status\"");
        assertThat(body).contains("\"enum\":[\"DRAFT\",\"PUBLISHED\",\"CANCELLED\",\"FINISHED\"]");
        assertThat(body).contains("\"415\"");
        assertThat(body).contains("Event is not reservable");
        assertThat((Object) JsonPath.read(body, "$.components.schemas['EventResponse'].properties.startsAt"))
                .as("EventResponse documents startsAt (#237, assumption 6)").isNotNull();
        assertThat((Object) JsonPath.read(body, "$.components.schemas['EventResponse'].properties.city"))
                .isNotNull();
    }

    @Test
    void apiDocs_listsSeatHoldEndpointsOfRunningService() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("/internal/events/{eventId}/seat-hold");
        assertThat(body).contains("/internal/events/{eventId}/seat-holds/{holdId}/release");
        assertThat(body).contains("/internal/events/{eventId}/seat-holds/{holdId}/sell");
        assertThat(body).contains("\"SeatHoldRequest\"");
        assertThat(body).contains("\"SeatHoldResponse\"");
    }

    @Test
    void apiDocs_listsOrganizerCreateEventOperation() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((Object) JsonPath.read(body, "$.paths['/api/events'].post")).isNotNull();
        assertThat(JsonPath.<List<Map<String, Object>>>read(body,
                "$.paths['/api/events'].post.parameters[?(@.name == 'X-User-Id' || @.name == 'X-User-Role')]"))
                .hasSize(2);
        assertThat((Object) JsonPath.read(body, "$.paths['/api/events'].post.responses['403']")).isNotNull();
        assertThat(body).contains("EventManagementResponse");
    }

    @Test
    void apiDocs_listsOrganizerReadOperations() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/mine'].get")).isNotNull();
        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{id}/management'].get")).isNotNull();
        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{id}/management'].get.responses['404']"))
                .isNotNull();
        assertThat(JsonPath.<List<Map<String, Object>>>read(body,
                "$.paths['/api/events/mine'].get.parameters[?(@.name == 'X-User-Id' || @.name == 'X-User-Role')]"))
                .hasSize(2);
        assertThat(body).contains("OwnerEventResponse");
        assertThat(body).contains("\"capacity\"");
        assertThat(body).contains("\"soldTickets\"");
    }

    @Test
    void apiDocs_listsPublishOperationWithItsConflictResponse() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{id}/publish'].post")).isNotNull();
        for (String code : List.of("200", "400", "401", "403", "404", "409")) {
            assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{id}/publish'].post.responses['" + code + "']"))
                    .as("response %s of POST /api/events/{id}/publish", code)
                    .isNotNull();
        }
        assertThat(JsonPath.<List<Map<String, Object>>>read(body,
                "$.paths['/api/events/{id}/publish'].post.parameters[?(@.name == 'X-User-Id' || @.name == 'X-User-Role')]"))
                .hasSize(2);
        assertThat((Object) JsonPath.read(body,
                "$.paths['/api/events/{id}/publish'].post.responses['200'].content['application/json']")).isNotNull();
    }

    /**
     * Issue #174: cancelling an event takes a reason and can end three ways for the caller - refunds
     * settled (200), refunds still running (202), or a rejection - so all of those plus the reason bounds
     * have to be in the contract the frontend is built against.
     */
    @Test
    void apiDocs_listsCancelOperationWithItsReasonBodyAndBothSuccessCodes() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{id}/cancel'].post")).isNotNull();
        for (String code : List.of("200", "202", "400", "401", "403", "404", "409")) {
            assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{id}/cancel'].post.responses['" + code + "']"))
                    .as("response %s of POST /api/events/{id}/cancel", code)
                    .isNotNull();
        }
        assertThat(JsonPath.<List<Map<String, Object>>>read(body,
                "$.paths['/api/events/{id}/cancel'].post.parameters[?(@.name == 'X-User-Id' || @.name == 'X-User-Role')]"))
                .hasSize(2);
        assertThat((Object) JsonPath.read(body,
                "$.paths['/api/events/{id}/cancel'].post.requestBody.content['application/json']"))
                .as("cancel takes a JSON body")
                .isNotNull();
        assertThat((Object) JsonPath.read(body,
                "$.paths['/api/events/{id}/cancel'].post.responses['202'].content['application/json']"))
                .as("202 answers the same representation as 200")
                .isNotNull();

        assertThat((Object) JsonPath.read(body, "$.components.schemas['EventCancelRequest'].properties.reason"))
                .isNotNull();
        assertThat((Object) JsonPath.read(body, "$.components.schemas['EventCancelRequest'].properties.reason.maxLength"))
                .isEqualTo(500);
        assertThat(JsonPath.<List<String>>read(body, "$.components.schemas['EventCancelRequest'].required"))
                .contains("reason");
        for (String field : List.of("status", "cancelReason", "refundsPending")) {
            assertThat((Object) JsonPath.read(body,
                    "$.components.schemas['EventCancelResponse'].properties['" + field + "']"))
                    .as("EventCancelResponse.%s", field)
                    .isNotNull();
        }
    }

    @Test
    void apiDocs_listsEditAndDeleteManagementOperationsWithUpdateRequestSchema() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{id}/management'].put")).isNotNull();
        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{id}/management'].delete")).isNotNull();
        for (String code : List.of("200", "400", "401", "403", "404", "409")) {
            assertThat((Object) JsonPath.read(body,
                    "$.paths['/api/events/{id}/management'].put.responses['" + code + "']"))
                    .as("response %s of PUT /api/events/{id}/management", code)
                    .isNotNull();
        }
        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{id}/management'].delete.responses['204']"))
                .as("204 of DELETE /api/events/{id}/management")
                .isNotNull();
        assertThat(JsonPath.<List<Map<String, Object>>>read(body,
                "$.paths['/api/events/{id}/management'].put.parameters[?(@.name == 'X-User-Id' || @.name == 'X-User-Role')]"))
                .hasSize(2);

        assertThat(body).contains("\"EventUpdateRequest\"");
        for (String field : List.of("name", "description", "venue", "city", "startsAt", "price", "capacity")) {
            assertThat((Object) JsonPath.read(body,
                    "$.components.schemas['EventUpdateRequest'].properties['" + field + "']"))
                    .as("EventUpdateRequest.%s", field)
                    .isNotNull();
        }
    }

    @Test
    void apiDocs_documentsPublishedEditSemanticsOnThePutOperation() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String operation = JsonPath.read(body, "$.paths['/api/events/{id}/management'].put.description");
        assertThat(operation)
                .as("PUT /api/events/{id}/management documents the published branch")
                .contains("PUBLISHED")
                .contains("past one")
                .contains("price is frozen");

        String conflict = JsonPath.read(body,
                "$.paths['/api/events/{id}/management'].put.responses['409'].description");
        assertThat(conflict).as("409 documents the frozen price").contains("Event Price Frozen");

        String validation = JsonPath.read(body,
                "$.paths['/api/events/{id}/management'].put.responses['400'].description");
        assertThat(validation)
                .as("400 documents the capacity floor naming both values")
                .contains("below the tickets already sold")
                .contains("requested values");
    }

    /**
     * Issue #215: the seat map is a public endpoint and the contract has to say so - a DRAFT or
     * CANCELLED event is documented as the 404 of a missing one instead of a leak of its plan.
     */
    @Test
    void apiDocs_documentsTheSeatMapAsPublicVisibilityOnly() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String description = JsonPath.read(body, "$.paths['/api/events/{id}/seats'].get.description");
        assertThat(description)
                .as("GET /api/events/{id}/seats documents its visibility rule")
                .contains("DRAFT")
                .contains("CANCELLED");
        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{id}/seats'].get.responses['404']"))
                .isNotNull();
        assertThat(JsonPath.<String>read(body, "$.paths['/api/events/{id}/seats'].get.responses['404'].description"))
                .contains("DRAFT");
    }

    /**
     * Issue #238: the quantity path and the seat path sell out of one and the same pool, so the contract
     * has to say that on both of them - and that a release can only credit a ticket once.
     */
    @Test
    void apiDocs_documentsTheTicketPoolSharedByBothReservationPaths() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String reservation = JsonPath.read(body, "$.paths['/internal/events/{id}/reservations'].post.description");
        assertThat(reservation)
                .as("POST /internal/events/{id}/reservations documents the pool shared with the seat holds")
                .contains("seat holds share one pool")
                .contains("HELD");
        assertThat(JsonPath.<String>read(body,
                "$.paths['/internal/events/{id}/reservations'].post.responses['409'].description"))
                .as("the sold-out answer documents that an exhausted pool changes nothing")
                .contains("nothing was reserved")
                .contains("no seat was held");

        String release = JsonPath.read(body, "$.paths['/internal/events/{id}/ticket-release'].post.description");
        assertThat(release)
                .as("POST /internal/events/{id}/ticket-release documents the one-credit rule")
                .contains("frees")
                .contains("counted twice");

        String hold = JsonPath.read(body, "$.paths['/internal/events/{eventId}/seat-hold'].post.description");
        assertThat(hold)
                .as("POST /api/events/{eventId}/seat-hold documents the pool shared with the quantity path")
                .contains("same pool")
                .contains("refuses the other");
    }

    @Test
    void apiDocs_doesNotListUnknownPaths() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("/api/unknown");
    }

    @Test
    void apiDocs_unknownGroupIsNotServed() throws Exception {
        int status = mockMvc.perform(get("/v3/api-docs/does-not-exist").accept(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getStatus();

        assertThat(status).isGreaterThanOrEqualTo(400);
    }
}
