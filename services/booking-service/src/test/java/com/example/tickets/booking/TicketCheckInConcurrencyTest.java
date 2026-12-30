package com.example.tickets.booking;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * N1 of issue #214 through the door scenario of #248: the same code scanned by two requests at the
 * same time. Both threads run the real {@link TicketCheckInService} against a real (in-memory)
 * database, each in its own transaction; the pessimistic lock on the booking row must serialize
 * them so exactly one submit succeeds and the second one observes the committed USED state and is
 * refused as an already-checked-in ticket - never a second USED write, never a lost check-in.
 * No test server is needed: the concurrency lives in the service and its transaction, so the test
 * calls it directly and binds no port at all.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TicketCheckInConcurrencyTest {

    /** Own database per run, generous lock timeout so the loser waits for the winner, never times out. */
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:checkin-conc-"
                + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
    }

    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-01T16:00:00Z");
    private static final LocalDateTime NOW = LocalDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
    private static final LocalDateTime STARTS_AT = LocalDateTime.of(2026, 6, 1, 19, 30);
    private static final long EVENT_ID = 750L;
    private static final long OWNER = 820L;

    @Autowired
    private TicketCheckInService ticketCheckInService;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private TicketRepository ticketRepository;

    @MockitoBean
    private java.time.Clock clock;

    @MockitoBean
    private EventServiceClient eventServiceClient;

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(FIXED_INSTANT);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(eventServiceClient.getManagedEvent(EVENT_ID, OWNER, "ORGANIZER"))
                .thenReturn(new OrganizerEventDetails(EVENT_ID, "PUBLISHED", STARTS_AT));
    }

    @Test
    void twoParallelCheckInsOfTheSameCode_resolveToExactlyOneSuccess() throws Exception {
        Booking booking = new Booking(null, EVENT_ID, "Customer " + OWNER, 1, Booking.Status.CONFIRMED,
                new BigDecimal("120.00"), NOW, NOW.plusMinutes(15));
        booking.setCustomerId(OWNER);
        long bookingId = bookingRepository.save(booking).getId();
        String code = "conc-" + UUID.randomUUID();
        ticketRepository.save(new Ticket(null, code, bookingId, EVENT_ID, "Parterre A 1",
                TicketStatus.VALID, NOW, null, null, "Guest One"));

        AuthenticatedPrincipal organizer = new AuthenticatedPrincipal(OWNER, "ORGANIZER");
        CountDownLatch start = new CountDownLatch(1);
        ConcurrentLinkedQueue<Object> outcomes = new ConcurrentLinkedQueue<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List.of(0, 1).forEach(ignore -> pool.submit(() -> {
                try {
                    start.await();
                    outcomes.add(ticketCheckInService.checkIn(EVENT_ID, code, organizer));
                } catch (Throwable t) {
                    outcomes.add(t);
                }
            }));
            start.countDown();
        }

        assertThat(outcomes).hasSize(2);
        List<Object> successes = outcomes.stream().filter(CheckInResponse.class::isInstance).toList();
        List<Object> refusals = outcomes.stream()
                .filter(TicketAlreadyCheckedInException.class::isInstance).toList();
        assertThat(successes).hasSize(1);
        assertThat(refusals).hasSize(1);

        Ticket ticket = ticketRepository.findByCode(code).orElseThrow();
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.USED);
        assertThat(ticket.getCheckedInAt()).isEqualTo(NOW);
        assertThat(ticket.getCheckedInBy()).isEqualTo(OWNER);

        // The first check-in time named to the loser is exactly the winner's stored one.
        CheckInResponse winner = (CheckInResponse) successes.get(0);
        TicketAlreadyCheckedInException loser = (TicketAlreadyCheckedInException) refusals.get(0);
        assertThat(loser.getCheckedInAt()).isEqualTo(winner.checkedInAt()).isEqualTo(NOW);
    }
}
