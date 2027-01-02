package com.example.tickets.event;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The sold-ticket counter and its atomic maintenance added in {@code V10__sold_tickets.sql}
 * (issue #158). Reservation and release have to move both columns in one statement and never let
 * the sold counter go negative on a release.
 */
@DataJpaTest
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Transactional
class EventSoldTicketsPersistenceTest {

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    @SuppressWarnings("unchecked")
    void freshBuild_appliesSoldTicketsMigration() {
        List<String> applied = entityManager
                .createNativeQuery(
                        "SELECT \"version\" FROM \"flyway_schema_history\" "
                                + "WHERE \"success\" = TRUE ORDER BY \"installed_rank\"")
                .getResultList();

        assertThat(applied).contains("10");
    }

    @Test
    void seededEventsWithFullSeats_defaultToZeroSoldTickets() {
        List<Event> seeded = eventRepository.findPublicEvents().stream()
                .filter(event -> "Rock Fest 2025".equals(event.getName()))
                .toList();

        assertThat(seeded).hasSize(1);
        assertThat(seeded.get(0).getSoldTickets()).isZero();
    }

    @Test
    void newEvent_defaultsToZeroSoldTicketsAndRoundTripsTheColumn() {
        Event event = savedEvent("Round Trip", 100, 0);
        assertThat(event.getSoldTickets()).isZero();

        event.setSoldTickets(15);
        eventRepository.saveAndFlush(event);
        entityManager.clear();

        Event found = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(found.getSoldTickets()).isEqualTo(15);
        assertThat(found.getAvailableTickets()).isEqualTo(100);
    }

    @Test
    void reservation_movesBothColumnsInOneAtomicUpdate() {
        Event event = savedEvent("Reserve Me", 10, 0);

        int updated = eventRepository.decreaseAvailableTickets(event.getId(), 3);
        entityManager.flush();
        entityManager.clear();

        assertThat(updated).isEqualTo(1);
        Event after = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(after.getAvailableTickets()).isEqualTo(7);
        assertThat(after.getSoldTickets()).isEqualTo(3);
        assertThat(after.getAvailableTickets() + after.getSoldTickets()).isEqualTo(10);
    }

    @Test
    void reservation_beyondAvailableUpdatesNothingAndLeavesColumnsAlone() {
        Event event = savedEvent("Over Sold", 2, 0);

        int updated = eventRepository.decreaseAvailableTickets(event.getId(), 5);
        entityManager.flush();
        entityManager.clear();

        assertThat(updated).isZero();
        Event unchanged = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(unchanged.getAvailableTickets()).isEqualTo(2);
        assertThat(unchanged.getSoldTickets()).isZero();
    }

    @Test
    void release_movesBothColumnsBackAndClampsSoldTicketsAtZero() {
        Event event = savedEvent("Release Me", 7, 3);

        eventRepository.increaseAvailableTickets(event.getId(), 2);
        entityManager.flush();
        entityManager.clear();
        Event released = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(released.getAvailableTickets()).isEqualTo(9);
        assertThat(released.getSoldTickets()).isEqualTo(1);

        // More released than sold: sold clamps at zero, availability still grows.
        eventRepository.increaseAvailableTickets(event.getId(), 5);
        entityManager.flush();
        entityManager.clear();
        Event clamped = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(clamped.getAvailableTickets()).isEqualTo(14);
        assertThat(clamped.getSoldTickets()).isZero();
    }

    private Event savedEvent(String name, int available, int sold) {
        Event event = new Event();
        event.setName(name);
        event.setVenue("Hall");
        event.setCity("Warsaw");
        event.setPrice(new BigDecimal("10.00"));
        event.setStartsAt(LocalDateTime.now().plusDays(30));
        event.setStatus(EventStatus.PUBLISHED);
        event.setOwnerId(900001L);
        event.setAvailableTickets(available);
        event.setSoldTickets(sold);
        return eventRepository.saveAndFlush(event);
    }
}
