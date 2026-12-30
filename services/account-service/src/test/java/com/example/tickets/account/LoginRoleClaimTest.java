package com.example.tickets.account;

import com.jayway.jsonpath.JsonPath;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The login JWT carries a {@code role} claim (issue #218, part of #214 req 1.1): accounts whose
 * e-mail is configured in {@code tickets.auth.organizer-emails} get ORGANIZER, everybody else
 * CUSTOMER. The gateway reads this claim and forwards it as {@code X-User-Role} (#143). Matching
 * ignores case differences; the list is evaluated at login only, so an issued token keeps its role
 * for its whole lifetime (stateless tokens, assumption 2).
 */
@SpringBootTest(properties = "tickets.auth.organizer-emails=organizer-218@example.com,"
        + "boss-218@example.com,organizer-upper-218@example.com")
class LoginRoleClaimTest {

    private static final String PASSWORD = "sup3rSecretPassword";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    private String roleClaimOfTokenFor(String email) throws Exception {
        customerRepository.save(new Customer(email, "Role Tester", passwordEncoder.encode(PASSWORD)));

        MvcResult result = mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s"}
                                """.formatted(email, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn();

        String body = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        return jwtService.verify(JsonPath.read(body, "$.token")).get("role", String.class);
    }

    @Test
    void login_configuredOrganizerEmail_tokenCarriesOrganizerRole() throws Exception {
        assertThat(roleClaimOfTokenFor("organizer-218@example.com"))
                .isEqualTo(AuthProperties.ROLE_ORGANIZER);
    }

    @Test
    void login_emailDiffersFromListOnlyInCase_tokenCarriesOrganizerRole() throws Exception {
        assertThat(roleClaimOfTokenFor("Organizer-Upper-218@Example.com"))
                .isEqualTo(AuthProperties.ROLE_ORGANIZER);
    }

    @Test
    void login_emailNotInList_tokenCarriesCustomerRole() throws Exception {
        assertThat(roleClaimOfTokenFor("plain-218@example.com"))
                .isEqualTo(AuthProperties.ROLE_CUSTOMER);
    }

    @Test
    void login_emailOnlySimilarToConfiguredOne_tokenCarriesCustomerRole() throws Exception {
        assertThat(roleClaimOfTokenFor("organizer-218@example.org"))
                .isEqualTo(AuthProperties.ROLE_CUSTOMER);
    }

    @Test
    void tokenIssuedBeforeListChange_keepsRoleFromIssuanceTime() {
        // boss-218@example.com is now in the organizer list, but a token minted while the account
        // still resolved to CUSTOMER keeps that role until it expires; only the next login re-reads
        // the list. This is the documented snapshot behaviour of stateless tokens (assumption 2).
        Customer customer = new Customer(999_218L, "boss-218@example.com", "Boss", "irrelevant", 0, null);

        Claims claims = jwtService.verify(jwtService.issue(customer, AuthProperties.ROLE_CUSTOMER));

        assertThat(claims.get("role", String.class)).isEqualTo(AuthProperties.ROLE_CUSTOMER);
    }
}
