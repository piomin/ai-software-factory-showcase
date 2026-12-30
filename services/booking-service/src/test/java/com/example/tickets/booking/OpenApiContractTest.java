package com.example.tickets.booking;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class OpenApiContractTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private EventServiceClient eventServiceClient;

    @MockitoBean
    private java.time.Clock clock;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @Test
    void apiDocs_returnsOpenApiDocumentListingBookingPaths() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("\"openapi\"");
        assertThat(body).contains("/api/bookings");
    }

    @Test
    void apiDocs_documentsTheCustomerTicketList() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((Object) JsonPath.read(body, "$.paths['/api/bookings/{id}/tickets'].get")).isNotNull();
        assertThat((Object) JsonPath.read(body,
                "$.paths['/api/bookings/{id}/tickets'].get.parameters[?(@.name == 'X-Customer-Id')][0]"))
                .isNotNull();
        for (String code : java.util.List.of("200", "401", "404", "409")) {
            assertThat((Object) JsonPath.read(body,
                    "$.paths['/api/bookings/{id}/tickets'].get.responses['" + code + "']"))
                    .as("response " + code + " is documented").isNotNull();
        }
        for (String field : java.util.List.of("code", "status", "seat", "event")) {
            assertThat((Object) JsonPath.read(body,
                    "$.components.schemas['BookingTicketResponse'].properties['" + field + "']"))
                    .as("field " + field + " is documented").isNotNull();
        }
        for (String field : java.util.List.of("name", "venue", "city", "date", "startsAt")) {
            assertThat((Object) JsonPath.read(body,
                    "$.components.schemas['TicketEventResponse'].properties['" + field + "']"))
                    .as("event field " + field + " is documented").isNotNull();
        }
    }

    /** #248: the organizer check-in contract - headers, the full answer range and the response shape. */
    @Test
    void apiDocs_documentsTheOrganizerCheckInEndpoint() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{eventId}/check-in'].post")).isNotNull();
        for (String header : java.util.List.of("X-User-Id", "X-User-Role")) {
            assertThat((Object) JsonPath.read(body,
                    "$.paths['/api/events/{eventId}/check-in'].post.parameters[?(@.name == '" + header + "')][0]"))
                    .as("header " + header + " is documented").isNotNull();
        }
        for (String code : java.util.List.of("200", "400", "401", "403", "404", "409", "503")) {
            assertThat((Object) JsonPath.read(body,
                    "$.paths['/api/events/{eventId}/check-in'].post.responses['" + code + "']"))
                    .as("response " + code + " is documented").isNotNull();
        }
        for (String field : java.util.List.of("guestName", "seat", "checkedInAt")) {
            assertThat((Object) JsonPath.read(body,
                    "$.components.schemas['CheckInResponse'].properties['" + field + "']"))
                    .as("field " + field + " is documented").isNotNull();
        }
        // The ticket code is the caller's input and must never appear in the answer schema.
        assertThatThrownBy(() -> JsonPath.read(body, "$.components.schemas['CheckInResponse'].properties['code']"))
                .isInstanceOf(com.jayway.jsonpath.PathNotFoundException.class);
    }

    /** #251: the organizer ticket list contract - headers, answer range, counters and code-free rows. */
    @Test
    void apiDocs_documentsTheOrganizerTicketListEndpoint() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((Object) JsonPath.read(body, "$.paths['/api/events/{eventId}/tickets'].get")).isNotNull();
        for (String header : java.util.List.of("X-User-Id", "X-User-Role")) {
            assertThat((Object) JsonPath.read(body,
                    "$.paths['/api/events/{eventId}/tickets'].get.parameters[?(@.name == '" + header + "')][0]"))
                    .as("header " + header + " is documented").isNotNull();
        }
        for (String code : java.util.List.of("200", "401", "403", "404", "503")) {
            assertThat((Object) JsonPath.read(body,
                    "$.paths['/api/events/{eventId}/tickets'].get.responses['" + code + "']"))
                    .as("response " + code + " is documented").isNotNull();
        }
        for (String field : java.util.List.of("issued", "checkedIn", "remaining", "tickets")) {
            assertThat((Object) JsonPath.read(body,
                    "$.components.schemas['OrganizerTicketListResponse'].properties['" + field + "']"))
                    .as("counter " + field + " is documented").isNotNull();
        }
        for (String field : java.util.List.of("guestName", "seat", "status", "checkedInAt")) {
            assertThat((Object) JsonPath.read(body,
                    "$.components.schemas['OrganizerTicketItemResponse'].properties['" + field + "']"))
                    .as("row field " + field + " is documented").isNotNull();
        }
        // N5: the roster is not a door credential - no row schema may carry a ticket code.
        assertThatThrownBy(() ->
                JsonPath.read(body, "$.components.schemas['OrganizerTicketItemResponse'].properties['code']"))
                .isInstanceOf(com.jayway.jsonpath.PathNotFoundException.class);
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
