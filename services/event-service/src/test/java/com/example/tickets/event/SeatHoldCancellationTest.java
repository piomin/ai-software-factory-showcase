package com.example.tickets.event;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Issue #226 / req 1.3 end to end on the real H2 schema with no event-service internals mocked: a seat
 * hold of an event that is then cancelled must not stay sellable. Cancelling the event frees its still
 * HELD seats in the very transaction that writes {@code CANCELLED}, so nothing waits to be sold, and the
 * later sell is refused with a 409 rather than turning a seat of a cancelled event SOLD. Only the
 * external booking-service sweep is stubbed - that is not an event-service internal and it lets the
 * cancellation settle with 200 instead of reaching for a live booking-service.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties =
        "spring.datasource.url=jdbc:h2:mem:seatholdcancel;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
class SeatHoldCancellationTest {

    private static final String EVENT = "Rock Fest 2025";
    private static final long OWNER = 900226L;
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String ORGANIZER = "ORGANIZER";
    private static final String REASON = "Artists cancelled the tour";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SeatRepository seatRepository;

    @MockitoBean
    private EventCancellationClient bookingClient;

    private MockMvc mockMvc;
    private long eventId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        eventId = eventRepository.findAll().stream()
                .filter(event -> event.getName().equals(EVENT))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected event '" + EVENT + "' to be seeded"))
                .getId();
        // a clean, on-sale fixture owned by the caller so both the hold and the cancel are allowed
        jdbcTemplate.update("UPDATE seats SET status = 'FREE', hold_reference = NULL WHERE event_id = ?", eventId);
        jdbcTemplate.update("DELETE FROM seat_holds WHERE event_id = ?", eventId);
        jdbcTemplate.update("UPDATE events SET status = 'PUBLISHED', owner_id = ?, "
                + "starts_at = DATEADD(HOUR, 19, CAST(DATEADD(DAY, 120, CURRENT_DATE) AS TIMESTAMP)) WHERE id = ?",
                OWNER, eventId);
        when(bookingClient.cancelEvent(eventId))
                .thenReturn(new EventCancellationSummary(eventId, 1, 0, 0, 0, true));
    }

    @Test
    void cancel_freesStillHeldSeats_soNoActiveHoldSurvivesAndTheSellIsRefused() throws Exception {
        List<Long> seatIds = seatIds(2);
        String holdId = holdSeats(seatIds);
        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(2)
                .allSatisfy(seat -> assertThat(seat.getStatus()).isEqualTo(SeatStatus.HELD));

        mockMvc.perform(cancel()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(2).allSatisfy(seat -> {
            assertThat(seat.getStatus())
                    .as("cancelling released the still-held seat in the same commit").isEqualTo(SeatStatus.FREE);
            assertThat(seat.getHoldReference()).as("the hold reference is dropped").isNull();
        });
        assertThat(countSeats(SeatStatus.HELD)).as("no active hold is left behind").isZero();

        mockMvc.perform(post(holdPath(holdId, "sell")))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Seat Hold Not Sellable"));

        assertThat(countSeats(SeatStatus.SOLD)).as("a hold of a cancelled event never sells a seat").isZero();
        assertThat(seatRepository.findByIdIn(seatIds)).allSatisfy(seat ->
                assertThat(seat.getStatus()).isEqualTo(SeatStatus.FREE));
    }

    @Test
    void cancel_thenSell_afterSeatWasAlreadySold_stillRefusesBecauseTheEventIsCancelled() throws Exception {
        // a seat that made it to SOLD before the cancellation stays SOLD for the refund sweep to free,
        // but the sell of the hold is refused because the event itself is off sale
        List<Long> seatIds = seatIds(2);
        String holdId = holdSeats(seatIds);
        mockMvc.perform(post(holdPath(holdId, "sell"))).andExpect(status().isNoContent());

        mockMvc.perform(cancel()).andExpect(status().isOk());

        mockMvc.perform(post(holdPath(holdId, "sell")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Seat Hold Not Sellable"));

        assertThat(countSeats(SeatStatus.SOLD)).as("the sell already done is not repeated by the refused call").isEqualTo(2);
    }

    private String holdPath(String holdId, String action) {
        return "/internal/events/" + eventId + "/seat-holds/" + holdId + "/" + action;
    }

    private String holdSeats(List<Long> seatIds) throws Exception {
        String body = "{\"seats\":[" + seatIds.stream().map(String::valueOf).collect(Collectors.joining(",")) + "]}";
        MvcResult result = mockMvc.perform(post("/internal/events/" + eventId + "/seat-hold")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.holdId");
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder cancel() {
        return post("/api/events/" + eventId + "/cancel")
                .header(USER_ID_HEADER, String.valueOf(OWNER))
                .header(USER_ROLE_HEADER, ORGANIZER)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON)
                .content("{\"reason\": \"" + REASON + "\"}");
    }

    private List<Long> seatIds(int count) {
        return seatRepository.findByEventId(eventId).stream()
                .map(Seat::getId)
                .sorted()
                .limit(count)
                .toList();
    }

    private long countSeats(SeatStatus status) {
        return seatRepository.countByEventIdAndStatus(eventId, status);
    }
}
