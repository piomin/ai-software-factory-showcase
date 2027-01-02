package com.example.tickets.account;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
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

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    private String apiDocs() throws Exception {
        return mockMvc.perform(get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void apiDocs_returnsOpenApiDocumentListingRegistrationEndpoint() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("\"openapi\"");
        assertThat(body).contains("/api/accounts/register");
        assertThat(body).contains("RegisterRequest");
        assertThat(body).contains("AccountResponse");
    }

    @Test
    void apiDocs_listsLoginAndLogoutEndpointsWithTheirDtos() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("/api/accounts/login");
        assertThat(body).contains("/api/accounts/logout");
        assertThat(body).contains("LoginRequest");
        assertThat(body).contains("TokenResponse");
        assertThat(body).contains("expiresInSeconds");
        // Logout is documented as client-side token disposal (stateless no-op).
        assertThat(body).contains("client-side");
    }

    @Test
    void apiDocs_documentsRetryAfterHeaderOnLoginUnauthorizedResponse() throws Exception {
        assertThat(apiDocs()).contains("Retry-After");
    }

    @Test
    void apiDocs_listsProfileEndpointsWithTheirDtos() throws Exception {
        String body = apiDocs();

        assertThat(body).contains("/api/accounts/me");
        assertThat(body).contains("/api/accounts/me/password");
        assertThat(body).contains("ProfileResponse");
        assertThat(body).contains("UpdateDisplayNameRequest");
        assertThat(body).contains("ChangePasswordRequest");
        // The gateway forwards the authenticated identity in this header; the contract must say so.
        assertThat(body).contains("X-Customer-Id");
        assertThat(body).contains("displayName");
    }

    @Test
    void apiDocs_doesNotListUnknownPaths() throws Exception {
        assertThat(apiDocs()).doesNotContain("/api/unknown");
    }

    @Test
    void apiDocs_unknownGroupIsNotServed() throws Exception {
        int status = mockMvc.perform(get("/v3/api-docs/does-not-exist").accept(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getStatus();

        assertThat(status).isGreaterThanOrEqualTo(400);
    }
}
