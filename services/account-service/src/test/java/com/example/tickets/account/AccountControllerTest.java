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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
    private static final String NEW_PASSWORD = "freshSecretPassword2";
    private static final String CUSTOMER_ID_HEADER = "X-Customer-Id";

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

    /** Problem Details body without the request-path-specific {@code instance} field. */
    private static String withoutInstance(String body) {
        return JsonPath.parse(body).delete("$.instance").jsonString();
    }

    private static List<String> violationFields(String body) {
        return JsonPath.read(body, "$.fieldErrors[*].field");
    }

    private static List<String> violationMessages(String body) {
        return JsonPath.read(body, "$.fieldErrors[*].message");
    }

    private static String displayNameJson(String displayName) {
        return """
                {"displayName": "%s"}
                """.formatted(displayName);
    }

    private static String changePasswordJson(String currentPassword, String newPassword) {
        return """
                {"currentPassword": "%s", "newPassword": "%s"}
                """.formatted(currentPassword, newPassword);
    }

    private String loggedMessages() {
        return logAppender.list.stream()
                .map(event -> event.getFormattedMessage())
                .reduce("", (left, right) -> left + "\n" + right);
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
        // No organizer list is configured in the test profile, so the default role is issued (issue #218).
        assertThat(claims.get("role", String.class)).isEqualTo(AuthProperties.ROLE_CUSTOMER);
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

    @Test
    void profile_returnsStoredEmailAndDisplayName() throws Exception {
        Customer customer = customerRepository.save(
                new Customer("profile-get@example.com", "Ada Lovelace", passwordEncoder.encode(PASSWORD)));

        MvcResult result = mockMvc.perform(get("/api/accounts/me").header(CUSTOMER_ID_HEADER, customer.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("profile-get@example.com"))
                .andExpect(jsonPath("$.displayName").value("Ada Lovelace"))
                .andReturn();

        String body = bodyOf(result);
        assertThat(body).doesNotContain(PASSWORD)
                .doesNotContain(customer.getPasswordHash())
                .doesNotContain("password");
        assertThat(loggedMessages()).doesNotContain(PASSWORD).doesNotContain(customer.getPasswordHash());
    }

    @Test
    void updateDisplayName_changesOnlyTheDisplayName() throws Exception {
        Customer customer = customerRepository.save(
                new Customer("patch-name@example.com", "Ada Lovelace", passwordEncoder.encode(PASSWORD)));
        String hashBefore = customer.getPasswordHash();

        mockMvc.perform(patch("/api/accounts/me")
                        .header(CUSTOMER_ID_HEADER, customer.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(displayNameJson("Ada King")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("patch-name@example.com"))
                .andExpect(jsonPath("$.displayName").value("Ada King"));

        Customer stored = customerRepository.findById(customer.getId()).orElseThrow();
        assertThat(stored.getDisplayName()).isEqualTo("Ada King");
        assertThat(stored.getEmail()).isEqualTo("patch-name@example.com");
        assertThat(stored.getPasswordHash()).isEqualTo(hashBefore);

        mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("patch-name@example.com", PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void updateDisplayName_blankOrTooLong_returns400AndLeavesNameUntouched() throws Exception {
        Customer customer = customerRepository.save(
                new Customer("patch-invalid@example.com", "Ada Lovelace", passwordEncoder.encode(PASSWORD)));

        MvcResult blank = mockMvc.perform(patch("/api/accounts/me")
                        .header(CUSTOMER_ID_HEADER, customer.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(displayNameJson("   ")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andReturn();
        assertThat(violationFields(bodyOf(blank))).contains("displayName");

        MvcResult tooLong = mockMvc.perform(patch("/api/accounts/me")
                        .header(CUSTOMER_ID_HEADER, customer.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(displayNameJson("x".repeat(81))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andReturn();
        assertThat(violationFields(bodyOf(tooLong))).contains("displayName");

        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getDisplayName())
                .isEqualTo("Ada Lovelace");
    }

    @Test
    void changePassword_correctCurrentPassword_returns204AndInvalidatesTheOldOne() throws Exception {
        Customer customer = customerRepository.save(
                new Customer("pw-change@example.com", "Ada", passwordEncoder.encode(PASSWORD)));
        String hashBefore = customer.getPasswordHash();

        MvcResult result = mockMvc.perform(put("/api/accounts/me/password")
                        .header(CUSTOMER_ID_HEADER, customer.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changePasswordJson(PASSWORD, NEW_PASSWORD)))
                .andExpect(status().isNoContent())
                .andReturn();

        assertThat(bodyOf(result)).isEmpty();
        Customer stored = customerRepository.findById(customer.getId()).orElseThrow();
        assertThat(stored.getPasswordHash()).isNotEqualTo(hashBefore);
        assertThat(passwordEncoder.matches(NEW_PASSWORD, stored.getPasswordHash())).isTrue();
        assertThat(passwordEncoder.matches(PASSWORD, stored.getPasswordHash())).isFalse();

        mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("pw-change@example.com", NEW_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());

        mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("pw-change@example.com", PASSWORD)))
                .andExpect(status().isUnauthorized());

        assertThat(loggedMessages()).doesNotContain(PASSWORD)
                .doesNotContain(NEW_PASSWORD)
                .doesNotContain(hashBefore)
                .doesNotContain(stored.getPasswordHash());
    }

    @Test
    void changePassword_wrongCurrentPassword_returns403AndOldPasswordStillWorks() throws Exception {
        Customer customer = customerRepository.save(
                new Customer("pw-wrong@example.com", "Ada", passwordEncoder.encode(PASSWORD)));
        String hashBefore = customer.getPasswordHash();

        MvcResult result = mockMvc.perform(put("/api/accounts/me/password")
                        .header(CUSTOMER_ID_HEADER, customer.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changePasswordJson("wrongCurrentPw1", NEW_PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Wrong Password"))
                .andExpect(jsonPath("$.detail").value("Current password is incorrect"))
                .andReturn();

        String body = bodyOf(result);
        assertThat(body).doesNotContain(PASSWORD)
                .doesNotContain("wrongCurrentPw1")
                .doesNotContain(NEW_PASSWORD)
                .doesNotContain(hashBefore);
        assertThat(loggedMessages()).doesNotContain(PASSWORD)
                .doesNotContain("wrongCurrentPw1")
                .doesNotContain(NEW_PASSWORD);

        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getPasswordHash()).isEqualTo(hashBefore);
        mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("pw-wrong@example.com", PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void changePassword_newPasswordShorterThanEight_returns400AndKeepsPassword() throws Exception {
        Customer customer = customerRepository.save(
                new Customer("pw-short@example.com", "Ada", passwordEncoder.encode(PASSWORD)));
        String hashBefore = customer.getPasswordHash();

        MvcResult result = mockMvc.perform(put("/api/accounts/me/password")
                        .header(CUSTOMER_ID_HEADER, customer.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changePasswordJson(PASSWORD, "sh0rtPw")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andReturn();

        String body = bodyOf(result);
        assertThat(violationFields(body)).contains("newPassword");
        assertThat(violationMessages(body)).anyMatch(message -> message.contains("at least 8"));
        assertThat(body).doesNotContain(PASSWORD).doesNotContain("sh0rtPw");
        assertThat(loggedMessages()).doesNotContain(PASSWORD).doesNotContain("sh0rtPw");

        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getPasswordHash()).isEqualTo(hashBefore);
        mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("pw-short@example.com", PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void profileEndpoints_withoutUsableCustomerIdentity_returnTheLoginFailureShaped401() throws Exception {
        MvcResult loginFailure = mockMvc.perform(post("/api/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("nobody-117@example.com", PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Invalid credentials"))
                .andExpect(jsonPath("$.detail").value("E-mail address or password is incorrect"))
                .andReturn();

        MvcResult missingHeader = mockMvc.perform(get("/api/accounts/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Invalid credentials"))
                .andReturn();

        MvcResult nonNumericHeader = mockMvc.perform(get("/api/accounts/me").header(CUSTOMER_ID_HEADER, "not-a-number"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andReturn();

        mockMvc.perform(patch("/api/accounts/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(displayNameJson("Anonymous")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/accounts/me/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changePasswordJson(PASSWORD, NEW_PASSWORD)))
                .andExpect(status().isUnauthorized());

        // Same shape as a login failure: Spring fills the Problem Details "instance" with the
        // request path, so everything except that path-specific field must match byte for byte.
        assertThat(withoutInstance(bodyOf(missingHeader))).isEqualTo(withoutInstance(bodyOf(loginFailure)));
        assertThat(withoutInstance(bodyOf(nonNumericHeader))).isEqualTo(withoutInstance(bodyOf(loginFailure)));
        assertThat(bodyOf(missingHeader)).isEqualTo(bodyOf(nonNumericHeader));
        assertThat(bodyOf(loginFailure)).doesNotContain(PASSWORD);
    }

    @Test
    void profileEndpoints_unknownCustomerId_return404() throws Exception {
        mockMvc.perform(get("/api/accounts/me").header(CUSTOMER_ID_HEADER, 987654321L))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Customer Not Found"))
                .andExpect(jsonPath("$.detail").value("No account exists for this identifier"));

        MvcResult patchUnknown = mockMvc.perform(patch("/api/accounts/me")
                        .header(CUSTOMER_ID_HEADER, 987654321L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(displayNameJson("Ghost")))
                .andExpect(status().isNotFound())
                .andReturn();

        mockMvc.perform(put("/api/accounts/me/password")
                        .header(CUSTOMER_ID_HEADER, 987654321L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changePasswordJson(PASSWORD, NEW_PASSWORD)))
                .andExpect(status().isNotFound());

        assertThat(bodyOf(patchUnknown)).doesNotContain(PASSWORD).doesNotContain(NEW_PASSWORD);
    }
}
