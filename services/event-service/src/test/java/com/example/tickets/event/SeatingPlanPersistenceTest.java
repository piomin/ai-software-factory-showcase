package com.example.tickets.event;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
class SeatingPlanPersistenceTest {

    private static final Set<String> SEEDED_EVENT_NAMES =
            Set.of("Rock Fest 2025", "Jazz Evening", "Classical Symphony");

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SectorRepository sectorRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Test
    void everyMigratedEventHasOneStandardSectorPricedWithTheEvent() {
        List<Event> events = eventsSeededBeforeV6();

        assertThat(events).as("events seeded by V2").hasSize(3);
        assertThat(events).allSatisfy(event -> assertThat(sectorRepository.findByEventId(event.getId()))
                .singleElement()
                .satisfies(sector -> {
                    assertThat(sector.getName()).isEqualTo("Standard");
                    assertThat(sector.getPrice()).isEqualByComparingTo(event.getPrice());
                    assertThat(sector.getPrice().scale()).isEqualTo(2);
                }));
    }

    @Test
    void freeSeatCountMatchesAvailableTicketsOfEveryMigratedEvent() {
        assertThat(eventsSeededBeforeV6()).allSatisfy(event -> {
            assertThat(event.getAvailableTickets()).isGreaterThan(0);
            assertThat(seatRepository.countByEventIdAndStatus(event.getId(), SeatStatus.FREE))
                    .isEqualTo(event.getAvailableTickets());
            assertThat(seatRepository.findByEventId(event.getId()))
                    .hasSize(event.getAvailableTickets())
                    .allSatisfy(seat -> {
                        assertThat(seat.getStatus()).isEqualTo(SeatStatus.FREE);
                        assertThat(seat.getHoldReference()).isNull();
                        assertThat(seat.getRowLabel()).isNotBlank();
                        assertThat(seat.getNumber()).isPositive();
                    });
        });
    }

    @Test
    void seatPriceAndSectorNameResolveThroughItsSector() {
        Event event = eventByName("Jazz Evening");
        Sector sector = sectorRepository.findByEventId(event.getId()).getFirst();

        Seat seat = seatRepository.findByEventId(event.getId()).getFirst();

        assertThat(seat.getSector().getName()).isEqualTo(sector.getName());
        assertThat(seat.getSector().getPrice()).isEqualByComparingTo(event.getPrice());
        assertThat(seat.getSectorId()).isEqualTo(sector.getId());
        assertThat(seat.getSectorName()).isEqualTo("Standard");
    }

    @Test
    void sameNumberInDifferentRowsOfTheSameSector_isAccepted() {
        Event event = eventByName("Jazz Evening");
        Sector sector = sectorRepository.findByEventId(event.getId()).getFirst();

        Seat first = seatRepository.saveAndFlush(new Seat(event.getId(), sector, "CT", 7));
        Seat second = seatRepository.saveAndFlush(new Seat(event.getId(), sector, "CU", 7));

        assertThat(first.getId()).isNotNull();
        assertThat(second.getId()).isNotNull();
        assertThat(seatRepository.countByEventIdAndStatus(event.getId(), SeatStatus.FREE))
                .isEqualTo(event.getAvailableTickets() + 2);
    }

    @Test
    void duplicateSeatForSameEventSectorRowAndNumber_isRejected() {
        Event event = eventByName("Jazz Evening");
        Sector sector = sectorRepository.findByEventId(event.getId()).getFirst();
        seatRepository.saveAndFlush(new Seat(event.getId(), sector, "CT", 1));

        assertThatThrownBy(() -> seatRepository.saveAndFlush(new Seat(event.getId(), sector, "CT", 1)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("UK_SEATS_EVENT_SECTOR_ROW_NUMBER");
    }

    /**
     * The rows V6 generated default plans for. The public catalogue fixtures inserted by V8 arrive
     * after that migration and are not bookable, so they deliberately have no plan.
     */
    private List<Event> eventsSeededBeforeV6() {
        return eventRepository.findAll()
                .stream()
                .filter(event -> SEEDED_EVENT_NAMES.contains(event.getName()))
                .toList();
    }

    private Event eventByName(String name) {
        return eventRepository.findAll()
                .stream()
                .filter(event -> event.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected event '" + name + "' to be seeded by V2"));
    }
}
