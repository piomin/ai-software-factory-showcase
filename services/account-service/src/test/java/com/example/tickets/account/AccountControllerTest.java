package com.example.tickets.account;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesRegex;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full slice without Spring Security auto-config (only spring-security-crypto is on the classpath),
 * so the real {@link PasswordEncoder} and the Flyway-managed customers table are exercised together.
 */
@SpringBootTest
class AccountControllerTest {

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

    private static String requestJson(String email, String displayName, String password) {
        return """
                {"email": "%s", "displayName": "%s", "password": "%s"}
                """.formatted(email, displayName, password);
    }

    private static String loginJson(String email, String password) {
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

    private static List<String> violationMessages(String body) {
        return JsonPath.read(body, "$.fieldErrors[*].message");
    }

    @Test
    void register_validRequest_returns201AndStoresBcryptHash() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("ada@example.com", "Ada Lovelace", PASSWORD)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", matchesRegex("/api/accounts/\\d+")))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.email").value("ada@example.com"))
                .andExpect(jsonPath("$.displayName").value("Ada Lovelace"))
                .andReturn();

        Customer stored = customerRepository.findByEmail("ada@example.com").orElseThrow();
        assertThat(stored.getPasswordHash()).isNotEqualTo(PASSWORD);
        assertThat(passwordEncoder.matches(PASSWORD, stored.getPasswordHash())).isTrue();

        String body = bodyOf(result);
        assertThat(body).doesNotContain(PASSWORD)
                .doesNotContain(stored.getPasswordHash())
                .doesNotContain("password");
    }

    @Test
    void register_duplicateEmail_returns409WithClearDetail() throws Exception {
        Customer existing = customerRepository.save(new Customer("dup@example.com", "Existing", passwordEncoder.encode(PASSWORD)));
        long customersBefore = customerRepository.count();

        MvcResult result = mockMvc.perform(post("/api/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("dup@example.com", "Impostor", "otherSecretPassword")))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Duplicate E-mail"))
                .andExpect(jsonPath("$.detail").value("An account with this e-mail address already exists"))
                .andReturn();

        assertThat(customerRepository.count()).isEqualTo(customersBefore);
        assertThat(customerRepository.findById(existing.getId()).orElseThrow().getDisplayName()).isEqualTo("Existing");

        String body = bodyOf(result);
        assertThat(body).doesNotContain("otherSecretPassword")
                .doesNotContain("sup3rSecretPassword")
                .doesNotContain(existing.getPasswordHash());
    }

    @Test
    void register_passwordShorterThanEight_returns400MentioningMinimumLength() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("short@example.com", "Short Password", "abc1234")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andReturn();

        String body = bodyOf(result);
        assertThat(violationFields(body)).contains("password");
        assertThat(violationMessages(body)).anyMatch(message -> message.contains("at least 8"));
        assertThat(body).doesNotContain("abc1234");
        assertThat(customerRepository.findByEmail("short@example.com")).isEmpty();
    }

    @Test
    void register_malformedEmail_returns400() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("not-an-email", "Ada", PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andReturn();

        String body = bodyOf(result);
        assertThat(violationFields(body)).contains("email");
        assertThat(body).doesNotContain(PASSWORD);
    }

    @Test
    void register_blankDisplayName_returns400() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("blank@example.com", "   ", PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andReturn();

        String body = bodyOf(result);
        assertThat(violationFields(body)).contains("displayName");
        assertThat(body).doesNotContain(PASSWORD);
    }

    @Test
    void register_neitherResponseNorLogsCarryThePasswordOrItsHash() throws Exception {
        String registeredBody = bodyOf(mockMvc.perform(post("/api/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("leaks@example.com", "Ada", PASSWORD)))
                .andExpect(status().isCreated())
                .andReturn());
        String storedHash = customerRepository.findByEmail("leaks@example.com").orElseThrow().getPasswordHash();

        String conflictBody = bodyOf(mockMvc.perform(post("/api/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("leaks@example.com", "Ada Again", "anotherSecretPw1")))
                .andExpect(status().isConflict())
                .andReturn());

        String invalidBody = bodyOf(mockMvc.perform(post("/api/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson("leaks@example.com", "Ada", "sh0rtPw")))
                .andExpect(status().isBadRequest())
                .andReturn());

        String logged = logAppender.list.stream()
                .map(event -> event.getFormattedMessage()
                        + (event.getThrowableProxy() == null ? "" : " " + event.getThrowableProxy().getMessage()))
                .reduce("", (left, right) -> left + "\n" + right);

        assertThat(logged).contains("Registered account id=")
                .doesNotContain(PASSWORD)
                .doesNotContain("anotherSecretPw1")
                .doesNotContain("sh0rtPw")
                .doesNotContain(storedHash);
        assertThat(registeredBody + conflictBody + invalidBody).doesNotContain(PASSWORD)
                .doesNotContain("anotherSecretPw1")
                .doesNotContain("sh0rtPw")
                .doesNotContain(storedHash);
    }

    @Test
    void login_correctCredentials_returns200WithSignedTokenCarryingClaims() throws Exception {
        Customer customer = customerRepository.save(
                new Customer("ada-login@example.com", "Ada Lovelace", passwordEncoder.encode(PASSWORD)));

        MvcResult result = mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("ada-login@example.com", PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.expiresInSeconds").value(3600))
                .andExpect(jsonPath("$.displayName").value("Ada Lovelace"))
                .andReturn();

        String body = bodyOf(result);
        assertThat(body).doesNotContain(PASSWORD)
                .doesNotContain(customer.getPasswordHash())
                .doesNotContain("password");

        Claims claims = jwtService.verify(JsonPath.read(body, "$.token"));
        assertThat(claims.getSubject()).isEqualTo(String.valueOf(customer.getId()));
        assertThat(claims.get("email", String.class)).isEqualTo("ada-login@example.com");
        assertThat(claims.get("displayName", String.class)).isEqualTo("Ada Lovelace");
        assertThat(claims.getIssuedAt()).isNotNull();
        assertThat(claims.getExpiration().getTime() - claims.getIssuedAt().getTime()).isEqualTo(3_600_000L);
    }

    @Test
    void login_unknownEmailAndWrongPassword_returnByteIdentical401AndLeakNothing() throws Exception {
        Customer customer = customerRepository.save(
                new Customer("known@example.com", "Known", passwordEncoder.encode(PASSWORD)));

        MvcResult unknownEmail = mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("nobody@example.com", PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Invalid credentials"))
                .andExpect(jsonPath("$.detail").value("E-mail address or password is incorrect"))
                .andReturn();

        MvcResult wrongPassword = mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("known@example.com", "wrongButLongEnough1")))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Invalid credentials"))
                .andExpect(jsonPath("$.detail").value("E-mail address or password is incorrect"))
                .andReturn();

        assertThat(bodyOf(unknownEmail)).isEqualTo(bodyOf(wrongPassword));
        assertThat(bodyOf(unknownEmail) + bodyOf(wrongPassword)).doesNotContain(PASSWORD)
                .doesNotContain("wrongButLongEnough1")
                .doesNotContain(customer.getPasswordHash());

        String logged = logAppender.list.stream()
                .map(event -> event.getFormattedMessage())
                .reduce("", (left, right) -> left + "\n" + right);
        assertThat(logged).doesNotContain(PASSWORD).doesNotContain("wrongButLongEnough1")
                .doesNotContain(customer.getPasswordHash());
    }

    @Test
    void login_malformedRequest_returns400ViaSharedValidationHandler() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("not-an-email", "   ")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andReturn();

        String body = bodyOf(result);
        assertThat(violationFields(body)).contains("email", "password");
        assertThat(body).doesNotContain(PASSWORD);
    }

    @Test
    void logout_returns204WithEmptyBody() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts/logout"))
                .andExpect(status().isNoContent())
                .andReturn();

        assertThat(bodyOf(result)).isEmpty();
    }
}
