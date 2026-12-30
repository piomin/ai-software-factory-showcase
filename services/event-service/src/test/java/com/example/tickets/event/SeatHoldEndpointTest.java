package com.example.tickets.event;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end behaviour of the seat hold / release / sell endpoints against the migrated H2 database,
 * so the atomicity rules - all seats of a request move together or none does - are exercised on a
 * real schema instead of against mocks.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties =
        "spring.datasource.url=jdbc:h2:mem:seathold;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000")
class SeatHoldEndpointTest {

    private static final String EVENT = "Rock Fest 2025";
    private static final String OTHER_EVENT = "Jazz Evening";
    private static final String UNKNOWN_HOLD = "00000000-0000-0000-0000-000000000000";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SectorRepository sectorRepository;

    @Autowired
    private SeatRepository seatRepository;

    private MockMvc mockMvc;
    private long eventId;
    private long otherEventId;
    private BigDecimal seatPrice;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        eventId = eventIdByName(EVENT);
        otherEventId = eventIdByName(OTHER_EVENT);
        seatPrice = sectorRepository.findByEventId(eventId).getFirst().getPrice();
    }

    @AfterEach
    void restoreSeededSeatState() {
        jdbcTemplate.update("UPDATE seats SET status = 'FREE', hold_reference = NULL");
        jdbcTemplate.update("DELETE FROM seat_holds");
        // a hold moves the event's sold / available counters (issue #227); put every event that has a
        // seating plan back to a full pool (available = its seat count, nothing sold) so one test's
        // counters can never leak into the next. Events without a plan keep their seeded pool.
        jdbcTemplate.update("""
                UPDATE events SET
                    available_tickets = (SELECT COUNT(*) FROM seats s WHERE s.event_id = events.id),
                    sold_tickets = 0
                WHERE EXISTS (SELECT 1 FROM seats s WHERE s.event_id = events.id)
                """);
        // the status rejection tests move the seeded event out of its on-sale state; put it back so
        // every later test starts from the PUBLISHED, not-yet-started fixture the 201 path expects.
        jdbcTemplate.update("UPDATE events SET status = 'PUBLISHED', "
                + "starts_at = DATEADD(HOUR, 19, CAST(DATEADD(DAY, 120, CURRENT_DATE) AS TIMESTAMP)) "
                + "WHERE id = ?", eventId);
    }

    @Test
    void holdSeats_returnsHoldWithSeatsAndTotalAndMarksSeatsHeld() throws Exception {
        List<Long> seatIds = seatIds(eventId, 3);

        MvcResult result = mockMvc.perform(hold(seatIds))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.holdId").isNotEmpty())
                .andExpect(jsonPath("$.seats.length()").value(3))
                .andExpect(jsonPath("$.seats[0].id").value(seatIds.get(0).intValue()))
                .andExpect(jsonPath("$.seats[0].sectorName").value("Standard"))
                .andExpect(jsonPath("$.seats[0].row").isNotEmpty())
                .andExpect(jsonPath("$.seats[0].number").isNumber())
                .andExpect(jsonPath("$.seats[0].price").value(closeTo(seatPrice.doubleValue(), 0.001)))
                .andExpect(jsonPath("$.seats[0].status").value("HELD"))
                .andExpect(jsonPath("$.totalAmount")
                        .value(closeTo(seatPrice.multiply(BigDecimal.valueOf(3)).doubleValue(), 0.001)))
                .andReturn();

        String holdId = JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.holdId");
        assertThat(holdId).isNotBlank();
        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(3).allSatisfy(seat -> {
            assertThat(seat.getStatus()).isEqualTo(SeatStatus.HELD);
            assertThat(seat.getHoldReference()).isEqualTo(holdId);
        });
    }

    @Test
    void releaseHold_freesSeatsAndClearsHoldReference() throws Exception {
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);

        mockMvc.perform(post(holdPath(holdId, "release")))
                .andExpect(status().isNoContent());

        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(2).allSatisfy(seat -> {
            assertThat(seat.getStatus()).isEqualTo(SeatStatus.FREE);
            assertThat(seat.getHoldReference()).isNull();
        });
    }

    @Test
    void releaseHold_calledTwice_isIdempotentAndStillReturns204() throws Exception {
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);

        mockMvc.perform(post(holdPath(holdId, "release"))).andExpect(status().isNoContent());
        mockMvc.perform(post(holdPath(holdId, "release"))).andExpect(status().isNoContent());

        assertThat(seatRepository.findByIdIn(seatIds)).allSatisfy(seat ->
                assertThat(seat.getStatus()).isEqualTo(SeatStatus.FREE));
    }

    @Test
    void sellHold_marksHeldSeatsSold() throws Exception {
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);

        mockMvc.perform(post(holdPath(holdId, "sell"))).andExpect(status().isNoContent());

        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(2).allSatisfy(seat ->
                assertThat(seat.getStatus()).isEqualTo(SeatStatus.SOLD));
    }

    @Test
    void sellHold_afterSell_returns409AndLeavesSeatsSoldOnce() throws Exception {
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);
        mockMvc.perform(post(holdPath(holdId, "sell"))).andExpect(status().isNoContent());

        mockMvc.perform(post(holdPath(holdId, "sell")))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Seat Hold Not Sellable"));

        assertThat(seatRepository.findByIdIn(seatIds)).allSatisfy(seat ->
                assertThat(seat.getStatus()).isEqualTo(SeatStatus.SOLD));
    }

    @Test
    void sellHold_withSeatNoLongerHeld_returns409AndSellsNothing() throws Exception {
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);
        jdbcTemplate.update("UPDATE seats SET status = 'SOLD' WHERE id = ?", seatIds.get(1));

        mockMvc.perform(post(holdPath(holdId, "sell")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Seat Hold Not Sellable"));

        assertThat(seatRepository.findByIdIn(List.of(seatIds.getFirst())).getFirst().getStatus())
                .as("the seat that was still HELD is rolled back - a hold is never half sold")
                .isEqualTo(SeatStatus.HELD);
    }

    @Test
    void sellHold_ofCancelledEvent_returns409AndSellsNothing() throws Exception {
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);
        jdbcTemplate.update("UPDATE events SET status = 'CANCELLED' WHERE id = ?", eventId);

        mockMvc.perform(post(holdPath(holdId, "sell")))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Seat Hold Not Sellable"));

        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(2).allSatisfy(seat ->
                assertThat(seat.getStatus())
                        .as("a hold of a cancelled event is never sold - no seat turns SOLD").isEqualTo(SeatStatus.HELD));
    }

    @Test
    void sellHold_ofAlreadyStartedEvent_returns409AndSellsNothing() throws Exception {
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);
        // stored as PUBLISHED but its start has passed since the hold, so the event reports FINISHED
        jdbcTemplate.update("UPDATE events SET starts_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.of(2000, 1, 1, 0, 0)), eventId);

        mockMvc.perform(post(holdPath(holdId, "sell")))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Seat Hold Not Sellable"));

        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(2).allSatisfy(seat ->
                assertThat(seat.getStatus()).isEqualTo(SeatStatus.HELD));
        assertThat(countSeats(eventId, SeatStatus.SOLD)).isZero();
    }

    @Test
    void releaseHold_afterSell_freesSoldSeatsAndMakesThemResellable() throws Exception {
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);
        mockMvc.perform(post(holdPath(holdId, "sell"))).andExpect(status().isNoContent());
        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(2).allSatisfy(seat ->
                assertThat(seat.getStatus()).isEqualTo(SeatStatus.SOLD));

        mockMvc.perform(post(holdPath(holdId, "release")))
                .andExpect(status().isNoContent());

        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(2).allSatisfy(seat -> {
            assertThat(seat.getStatus()).isEqualTo(SeatStatus.FREE);
            assertThat(seat.getHoldReference()).isNull();
        });

        String nextHoldId = holdSeats(seatIds);
        assertThat(nextHoldId).isNotEqualTo(holdId);
        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(2).allSatisfy(seat -> {
            assertThat(seat.getStatus()).isEqualTo(SeatStatus.HELD);
            assertThat(seat.getHoldReference()).isEqualTo(nextHoldId);
        });
    }

    @Test
    void releaseHold_afterSell_calledTwice_freesSoldSeatsExactlyOnce() throws Exception {
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);
        mockMvc.perform(post(holdPath(holdId, "sell"))).andExpect(status().isNoContent());

        mockMvc.perform(post(holdPath(holdId, "release"))).andExpect(status().isNoContent());
        mockMvc.perform(post(holdPath(holdId, "release"))).andExpect(status().isNoContent());

        assertThat(seatRepository.findByIdIn(seatIds)).hasSize(2).allSatisfy(seat -> {
            assertThat(seat.getStatus()).isEqualTo(SeatStatus.FREE);
            assertThat(seat.getHoldReference()).isNull();
        });
        assertThat(countSeats(eventId, SeatStatus.SOLD)).isZero();
    }

    @Test
    void releaseHold_afterSell_leavesOtherBookingsSoldSeatsAlone() throws Exception {
        List<Long> seatIds = seatIds(eventId, 3);
        String holdId = holdSeats(seatIds);
        mockMvc.perform(post(holdPath(holdId, "sell"))).andExpect(status().isNoContent());
        long foreignSoldId = seatIds.get(1);
        long orphanSoldId = seatIds.get(2);
        jdbcTemplate.update("UPDATE seats SET status = 'SOLD', hold_reference = 'other-hold' WHERE id = ?", foreignSoldId);
        jdbcTemplate.update("UPDATE seats SET status = 'SOLD', hold_reference = NULL WHERE id = ?", orphanSoldId);

        mockMvc.perform(post(holdPath(holdId, "release"))).andExpect(status().isNoContent());

        assertThat(seatRepository.findByIdIn(List.of(seatIds.getFirst())).getFirst().getStatus())
                .as("only the sold seat still carrying our hold reference is freed")
                .isEqualTo(SeatStatus.FREE);
        assertThat(seatRepository.findByIdIn(List.of(foreignSoldId)).getFirst().getStatus())
                .as("another booking's sold seat keeps its own hold reference and stays SOLD")
                .isEqualTo(SeatStatus.SOLD);
        assertThat(seatRepository.findByIdIn(List.of(foreignSoldId)).getFirst().getHoldReference())
                .isEqualTo("other-hold");
        assertThat(seatRepository.findByIdIn(List.of(orphanSoldId)).getFirst().getStatus())
                .isEqualTo(SeatStatus.SOLD);
    }

    @Test
    void holdSeats_withAlreadyHeldSeat_returns409ListingOnlyThatSeatAndHoldsNothing() throws Exception {
        List<Long> seatIds = seatIds(eventId, 3);
        long takenId = seatIds.get(1);
        jdbcTemplate.update("UPDATE seats SET status = 'HELD', hold_reference = 'other-hold' WHERE id = ?", takenId);

        mockMvc.perform(hold(seatIds))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Seats unavailable"))
                .andExpect(jsonPath("$.detail").value(containsString("seat " + takenId)))
                .andExpect(jsonPath("$.unavailableSeats.length()").value(1))
                .andExpect(jsonPath("$.unavailableSeats[0].id").value((int) takenId))
                .andExpect(jsonPath("$.unavailableSeats[0].sectorName").value("Standard"))
                .andExpect(jsonPath("$.unavailableSeats[0].row").isNotEmpty())
                .andExpect(jsonPath("$.unavailableSeats[0].number").isNumber())
                .andExpect(jsonPath("$.unavailableSeats[0].status").value("HELD"));

        assertThat(heldSeatsOutsideOtherHold()).isZero();
        assertThat(seatRepository.findByIdIn(List.of(takenId)).getFirst().getHoldReference()).isEqualTo("other-hold");
    }

    @Test
    void holdSeats_withAlreadySoldSeat_returns409ListingSoldSeatAndHoldsNothing() throws Exception {
        List<Long> seatIds = seatIds(eventId, 2);
        long soldId = seatIds.get(0);
        jdbcTemplate.update("UPDATE seats SET status = 'SOLD', hold_reference = NULL WHERE id = ?", soldId);

        mockMvc.perform(hold(seatIds))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.unavailableSeats.length()").value(1))
                .andExpect(jsonPath("$.unavailableSeats[0].id").value((int) soldId))
                .andExpect(jsonPath("$.unavailableSeats[0].status").value("SOLD"));

        assertThat(heldSeatsOutsideOtherHold()).isZero();
    }

    @Test
    void holdSeats_withDuplicatedSeatId_returns400AndHoldsNothing() throws Exception {
        long seatId = seatIds(eventId, 1).getFirst();

        mockMvc.perform(hold(List.of(seatId, seatId)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.detail").value(containsString("only be requested once")));

        assertThat(countSeats(eventId, SeatStatus.HELD)).isZero();
    }

    @Test
    void holdSeats_withSeatOfAnotherEvent_returns400AndHoldsNothing() throws Exception {
        long foreignSeatId = seatIds(otherEventId, 1).getFirst();

        mockMvc.perform(hold(List.of(seatIds(eventId, 1).getFirst(), foreignSeatId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value(containsString("another event")));

        assertThat(countSeats(eventId, SeatStatus.HELD)).isZero();
        assertThat(countSeats(otherEventId, SeatStatus.HELD)).isZero();
    }

    @Test
    void holdSeats_withUnknownSeatId_returns400AndHoldsNothing() throws Exception {
        mockMvc.perform(hold(List.of(9_999_999L, seatIds(eventId, 1).getFirst())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value(containsString("do not exist")));

        assertThat(countSeats(eventId, SeatStatus.HELD)).isZero();
    }

    @Test
    void holdSeats_withMoreThanTenSeats_returns400() throws Exception {
        mockMvc.perform(hold(seatIds(eventId, 11)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Bad Request"));

        assertThat(countSeats(eventId, SeatStatus.HELD)).isZero();
    }

    @Test
    void holdSeats_withNoSeats_returns400() throws Exception {
        mockMvc.perform(hold(List.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        assertThat(countSeats(eventId, SeatStatus.HELD)).isZero();
    }

    @Test
    void holdSeats_unknownEvent_returns404() throws Exception {
        mockMvc.perform(post("/internal/events/999999/seat-hold")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(seatsJson(List.of(1L, 2L))))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Event Not Found"))
                .andExpect(jsonPath("$.detail").value("Event not found for id: 999999"));
    }

    @Test
    void holdSeats_draftEvent_returns4xxProblemDetailAndHoldsNothing() throws Exception {
        jdbcTemplate.update("UPDATE events SET status = 'DRAFT' WHERE id = ?", eventId);
        List<Long> seatIds = seatIds(eventId, 2);

        mockMvc.perform(hold(seatIds))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.title").value("Event Not Reservable"))
                .andExpect(jsonPath("$.detail").value(containsString("not reservable")));

        assertThat(countSeats(eventId, SeatStatus.HELD)).isZero();
    }

    @Test
    void holdSeats_cancelledEvent_returns4xxProblemDetailAndHoldsNothing() throws Exception {
        jdbcTemplate.update("UPDATE events SET status = 'CANCELLED' WHERE id = ?", eventId);
        List<Long> seatIds = seatIds(eventId, 2);

        mockMvc.perform(hold(seatIds))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.title").value("Event Not Reservable"))
                .andExpect(jsonPath("$.detail").value(containsString("not reservable")));

        assertThat(countSeats(eventId, SeatStatus.HELD)).isZero();
    }

    @Test
    void holdSeats_startedEvent_returns4xxProblemDetailAndHoldsNothing() throws Exception {
        // stored as PUBLISHED but its start already passed, so the event reports FINISHED
        jdbcTemplate.update("UPDATE events SET starts_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.of(2000, 1, 1, 0, 0)), eventId);
        List<Long> seatIds = seatIds(eventId, 2);

        mockMvc.perform(hold(seatIds))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.title").value("Event Not Reservable"))
                .andExpect(jsonPath("$.detail").value(containsString("not reservable")));

        assertThat(countSeats(eventId, SeatStatus.HELD)).isZero();
    }

    @Test
    void releaseHold_unknownHold_returns404() throws Exception {
        mockMvc.perform(post(holdPath(UNKNOWN_HOLD, "release")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Seat Hold Not Found"));
    }

    @Test
    void sellHold_unknownHold_returns404() throws Exception {
        mockMvc.perform(post(holdPath(UNKNOWN_HOLD, "sell")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Seat Hold Not Found"));
    }

    @Test
    void releaseHold_ofAnotherEvent_returns404() throws Exception {
        String holdId = holdSeats(seatIds(eventId, 1));

        mockMvc.perform(post("/internal/events/" + otherEventId + "/seat-holds/" + holdId + "/release"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Seat Hold Not Found"));

        assertThat(seatRepository.findByIdIn(seatIds(eventId, 1)).getFirst().getStatus()).isEqualTo(SeatStatus.HELD);
    }

    @Test
    void holdSeats_movesSoldAndAvailableCountersByTheSeatCount() throws Exception {
        int[] before = counters(eventId);
        List<Long> seatIds = seatIds(eventId, 3);

        mockMvc.perform(hold(seatIds)).andExpect(status().isCreated());

        assertThat(counters(eventId)).as("available down, sold up by the 3 held seats")
                .containsExactly(before[0] - 3, before[1] + 3);
        assertThat(counters(eventId)[0] + counters(eventId)[1])
                .as("the capacity availableTickets + soldTickets never drifts").isEqualTo(before[0] + before[1]);
    }

    @Test
    void releaseHold_afterHold_restoresTheCounters() throws Exception {
        int[] before = counters(eventId);
        List<Long> seatIds = seatIds(eventId, 3);
        String holdId = holdSeats(seatIds);
        assertThat(counters(eventId)).containsExactly(before[0] - 3, before[1] + 3);

        mockMvc.perform(post(holdPath(holdId, "release"))).andExpect(status().isNoContent());

        assertThat(counters(eventId)).as("the held seats are given back to the pool")
                .containsExactly(before[0], before[1]);
    }

    @Test
    void releaseHold_afterSell_restoresTheCountersExactlyOnce() throws Exception {
        int[] before = counters(eventId);
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);
        mockMvc.perform(post(holdPath(holdId, "sell"))).andExpect(status().isNoContent());

        assertThat(counters(eventId)).as("selling does not count a seat a second time")
                .containsExactly(before[0] - 2, before[1] + 2);

        mockMvc.perform(post(holdPath(holdId, "release"))).andExpect(status().isNoContent());

        assertThat(counters(eventId)).as("the refund of a paid hold returns both tickets")
                .containsExactly(before[0], before[1]);
    }

    @Test
    void releaseHold_calledTwice_restoresTheCountersOnlyOnce() throws Exception {
        int[] before = counters(eventId);
        List<Long> seatIds = seatIds(eventId, 2);
        String holdId = holdSeats(seatIds);
        assertThat(counters(eventId)).containsExactly(before[0] - 2, before[1] + 2);

        mockMvc.perform(post(holdPath(holdId, "release"))).andExpect(status().isNoContent());
        assertThat(counters(eventId)).containsExactly(before[0], before[1]);

        mockMvc.perform(post(holdPath(holdId, "release"))).andExpect(status().isNoContent());

        assertThat(counters(eventId)).as("a second release frees no seat and therefore restores nothing")
                .containsExactly(before[0], before[1]);
    }

    @Test
    void holdSeats_beyondTheTicketPool_isRefusedAndLeavesSeatsAndCountersUntouched() throws Exception {
        int[] before = counters(eventId);
        // fewer tickets in the pool than free seats: the conditional counter update must refuse the
        // hold even though the seats themselves are free, so overselling stays impossible (N2).
        jdbcTemplate.update("UPDATE events SET available_tickets = 1 WHERE id = ?", eventId);
        List<Long> seatIds = seatIds(eventId, 2);

        mockMvc.perform(hold(seatIds))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409));

        assertThat(counters(eventId)).as("a refused hold moves neither the seats nor the counters")
                .containsExactly(1, before[1]);
        assertThat(countSeats(eventId, SeatStatus.HELD)).isZero();
    }

    private MockHttpServletRequestBuilder hold(List<Long> seatIds) {
        return post("/internal/events/" + eventId + "/seat-hold")
                .contentType(MediaType.APPLICATION_JSON)
                .content(seatsJson(seatIds));
    }

    private String seatsJson(List<Long> seatIds) {
        return "{\"seats\":[" + seatIds.stream().map(String::valueOf).collect(Collectors.joining(",")) + "]}";
    }

    private String holdPath(String holdId, String action) {
        return "/internal/events/" + eventId + "/seat-holds/" + holdId + "/" + action;
    }

    private String holdSeats(List<Long> seatIds) throws Exception {
        MvcResult result = mockMvc.perform(hold(seatIds))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.holdId");
    }

    private List<Long> seatIds(long eventId, int count) {
        return seatRepository.findByEventId(eventId).stream()
                .map(Seat::getId)
                .sorted()
                .limit(count)
                .toList();
    }

    private long eventIdByName(String name) {
        return eventRepository.findAll().stream()
                .filter(event -> event.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected event '" + name + "' to be seeded by V2"))
                .getId();
    }

    private long countSeats(long eventId, SeatStatus status) {
        return seatRepository.countByEventIdAndStatus(eventId, status);
    }

    /** The event's persisted ticket pool straight from the database: {@code [availableTickets, soldTickets]}. */
    private int[] counters(long eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT available_tickets, sold_tickets FROM events WHERE id = ?",
                (rs, rowNum) -> new int[]{rs.getInt(1), rs.getInt(2)},
                eventId);
    }

    private long heldSeatsOutsideOtherHold() {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM seats
                WHERE status <> 'FREE' AND hold_reference IS NOT NULL AND hold_reference <> 'other-hold'
                """, Long.class);
        return count == null ? 0 : count;
    }
}
