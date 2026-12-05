package com.example.tickets.account;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Login endpoint (req 1.1-1.3): the role claim comes from the organizer list or the configured role,
 * the token is a real HS256 signature, and failures are RFC 9457 answers that leak nothing. Accounts
 * are configured in {@code src/test/resources/application.properties}.
 */
@SpringBootTest
class LoginControllerTest {

    private static final String PASSWORD = "loginPassword123";
    private static final String HASHED_PASSWORD = "hashedPassword123";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private AccountsProperties accountsProperties;

    private MockMvc mockMvc;

    private ListAppender<ILoggingEvent> logAppender;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        logAppender = new ListAppender<>();
        logAppender.start();
        loggerContext().getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        loggerContext().getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).detachAppender(logAppender);
        logAppender.stop();
    }

    private static LoggerContext loggerContext() {
        return (LoggerContext) LoggerFactory.getILoggerFactory();
    }

    private static String requestJson(String email, String password) {
        return """
                {"email": "%s", "password": "%s"}
                """.formatted(email, password);
    }

    private static String bodyOf(MvcResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static List<String> violationFields(String body) {
        return JsonPath.read(body, "$.fieldErrors[*].field");
    }

    private String login(String email, String password) throws Exception {
        return bodyOf(mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson(email, password)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email.toLowerCase()))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn());
    }

    private JWTClaimsSet claimsOf(String responseBody) throws Exception {
        String token = JsonPath.read(responseBody, "$.token");
        SignedJWT signed = SignedJWT.parse(token);
        // The configured property value is the HS256 key as it stands, so any service that knows the
        // secret can verify the token without this module.
        JWSVerifier verifier = new MACVerifier(accountsProperties.jwt().secret());
        assertThat(signed.verify(verifier)).as("token signed with the configured HS256 key").isTrue();
        return signed.getJWTClaimsSet();
    }

    @Test
    void loginEMailListedAsOrganizer_returnsTokenWithOrganizerRole() throws Exception {
        String body = login("organizer@example.com", PASSWORD);

        JWTClaimsSet claims = claimsOf(body);
        assertThat(claims.getSubject()).isEqualTo("organizer@example.com");
        assertThat(claims.getStringClaim("role")).isEqualTo("ORGANIZER");
        assertThat((String) JsonPath.read(body, "$.role")).isEqualTo("ORGANIZER");
    }

    @Test
    void loginEMailNotListedAsOrganizer_returnsTokenWithCustomerRole() throws Exception {
        String body = login("customer@example.com", PASSWORD);

        JWTClaimsSet claims = claimsOf(body);
        assertThat(claims.getSubject()).isEqualTo("customer@example.com");
        assertThat(claims.getStringClaim("role")).isEqualTo("CUSTOMER");
        assertThat((String) JsonPath.read(body, "$.role")).isEqualTo("CUSTOMER");
    }

    @Test
    void loginEMailLookupIsCaseInsensitive_butClaimCarriesConfiguredEMail() throws Exception {
        String body = bodyOf(mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("ORGANIZER@Example.com", PASSWORD)))
                .andExpect(status().isOk())
                .andReturn());

        assertThat((String) JsonPath.read(body, "$.email")).isEqualTo("organizer@example.com");
        assertThat(claimsOf(body).getStringClaim("role")).isEqualTo("ORGANIZER");
    }

    @Test
    void loginWithRoleFromConfigurationAndNoOrganizerEntry_returnsOrganizerRole() throws Exception {
        assertThat((String) JsonPath.read(login("staff@example.com", PASSWORD), "$.role")).isEqualTo("ORGANIZER");
    }

    @Test
    void loginWithBcryptConfiguredPassword_returnsTokenWithCustomerRole() throws Exception {
        String body = bodyOf(mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("hashed@example.com", HASHED_PASSWORD)))
                .andExpect(status().isOk())
                .andReturn());

        assertThat((String) JsonPath.read(body, "$.role")).isEqualTo("CUSTOMER");
        assertThat(claimsOf(body).getSubject()).isEqualTo("hashed@example.com");
    }

    @Test
    void tokenCarriesConfiguredLifetime() throws Exception {
        JWTClaimsSet claims = claimsOf(login("customer@example.com", PASSWORD));
        Instant issuedAt = claims.getIssueTime().toInstant();
        Instant expiresAt = claims.getExpirationTime().toInstant();
        Duration lifetime = Duration.between(issuedAt, expiresAt);

        assertThat(lifetime).isBetween(Duration.ofMinutes(4), accountsProperties.jwt().ttl());
        assertThat(expiresAt).isAfter(Instant.now());
    }

    @Test
    void loginWrongPassword_returns401ProblemDetails() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("customer@example.com", "wrongPassword123")))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Invalid Credentials"))
                .andExpect(jsonPath("$.detail").value("The e-mail or password is incorrect"))
                .andReturn();

        String body = bodyOf(result);
        assertThat(body).doesNotContain("wrongPassword123")
                .doesNotContain("token")
                .doesNotContain("$2a$");
    }

    @Test
    void loginUnknownEMail_answersExactlyLikeAWrongPassword() throws Exception {
        MvcResult unknown = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("nobody@example.com", PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andReturn();
        MvcResult wrongPassword = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("customer@example.com", "wrongPassword123")))
                .andExpect(status().isUnauthorized())
                .andReturn();

        assertThat(bodyOf(unknown)).isEqualTo(bodyOf(wrongPassword));
        assertThat(bodyOf(unknown)).doesNotContain(PASSWORD);
    }

    @Test
    void loginAccountWithoutConfiguredPassword_returns401() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("locked@example.com", PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.title").value("Invalid Credentials"));
    }

    @Test
    void loginWithoutPassword_returns400ValidationProblem() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "customer@example.com"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andReturn();

        assertThat(violationFields(bodyOf(result))).contains("password");
    }

    @Test
    void loginMalformedEMail_returns400ValidationProblem() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("not-an-email", PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andReturn();

        assertThat(violationFields(bodyOf(result))).contains("email");
    }

    @Test
    void rejectedLoginsAreLoggedWithoutThePassword() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("customer@example.com", "guessedSecretPw1")))
                .andExpect(status().isUnauthorized());
        login("organizer@example.com", PASSWORD);

        String logged = logAppender.list.stream()
                .map(event -> event.getFormattedMessage()
                        + (event.getThrowableProxy() == null ? "" : " " + event.getThrowableProxy().getMessage()))
                .reduce("", (left, right) -> left + "\n" + right);

        assertThat(logged).contains("Login rejected")
                .doesNotContain("guessedSecretPw1")
                .doesNotContain(PASSWORD)
                .doesNotContain(HASHED_PASSWORD);
    }
}
