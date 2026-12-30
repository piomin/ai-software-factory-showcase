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
