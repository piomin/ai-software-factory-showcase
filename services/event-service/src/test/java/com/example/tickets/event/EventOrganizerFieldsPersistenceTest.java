package com.example.tickets.event;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
class EventOrganizerFieldsPersistenceTest {

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    @SuppressWarnings("unchecked")
    void freshBuild_appliesAllMigrationsUpToV8() {
        List<String> applied = entityManager
                .createNativeQuery(
                        "SELECT \"version\" FROM \"flyway_schema_history\" "
                                + "WHERE \"success\" = TRUE ORDER BY \"installed_rank\"")
                .getResultList();

        assertThat(applied).contains("1", "2", "3", "4", "5", "6", "7", "8");
    }

    @Test
    void seededRows_arePublishedWithNullOwnerAndBackfilledStartsAt() {
        List<Event> seeded = eventRepository.findAll().stream()
                .filter(event -> event.getName().equals("Rock Fest 2025")
                        || event.getName().equals("Jazz Evening")
                        || event.getName().equals("Classical Symphony"))
                .toList();

        assertThat(seeded).hasSize(3);
        assertThat(seeded).allSatisfy(event -> {
            assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED);
            assertThat(event.getOwnerId()).isNull();
            // V7 leaves both empty, V8 fills them with the public catalogue text.
            assertThat(event.getCity()).isNotBlank();
            assertThat(event.getDescription()).isNotBlank();
            assertThat(event.getCancelReason()).isNull();
            assertThat(event.isCancellationPending()).isFalse();
            assertThat(event.getStartsAt()).isNotNull();
            assertThat(event.getStartsAt().toLocalTime()).hasHour(19).hasMinute(0);
            assertThat(event.getDate()).isEqualTo(event.getStartsAt().toLocalDate());
        });
    }

    @Test
    void newEntity_roundTripsAllNewFields() {
        Event event = new Event(null, "Organizer Gala", "Old Town Hall",
                LocalDate.of(2026, 9, 1), 120, new BigDecimal("30.00"));
        event.setStatus(EventStatus.PUBLISHED);
        event.setOwnerId(42L);
        event.setCity("Krakow");
        event.setDescription("An evening of chamber music.");
        event.setCancelReason("Vendor withdrew");
        event.setCancellationPending(true);
        event.setStartsAt(LocalDateTime.of(2026, 9, 1, 20, 30));

        Event saved = eventRepository.saveAndFlush(event);
        entityManager.clear();

        Event found = eventRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(found.getOwnerId()).isEqualTo(42L);
        assertThat(found.getCity()).isEqualTo("Krakow");
        assertThat(found.getDescription()).isEqualTo("An evening of chamber music.");
        assertThat(found.getCancelReason()).isEqualTo("Vendor withdrew");
        assertThat(found.isCancellationPending()).isTrue();
        assertThat(found.getStartsAt()).isEqualTo(LocalDateTime.of(2026, 9, 1, 20, 30));
        assertThat(found.getDate()).isEqualTo(LocalDate.of(2026, 9, 1));
    }

    @Test
    void newEntity_defaultsToDraftWithNullOwnerUntilPublished() {
        Event event = new Event(null, "Backyard Gig", "Garage", LocalDate.of(2026, 10, 5), 20);

        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(event.getOwnerId()).isNull();
        assertThat(event.getCity()).isEmpty();
        assertThat(event.getDescription()).isEmpty();
        assertThat(event.getStartsAt()).isNull();
    }

    /**
     * A draft shaped the way {@code EventService} creates one (issue #149) must stay invisible to the
     * public queries of master and keep {@code date} in sync with {@code startsAt}.
     */
    @Test
    void draftWithOwner_isHiddenFromPublicQueriesAndKeepsDateInSyncWithStartsAt() {
        Event draft = new Event();
        draft.setName("Rehearsal Night");
        draft.setVenue("Basement Studio");
        draft.setCity("Gdansk");
        draft.setStartsAt(LocalDateTime.of(2026, 11, 13, 20, 0));
        draft.setPrice(new BigDecimal("25.00"));
        draft.setAvailableTickets(80);
        draft.setStatus(EventStatus.DRAFT);
        draft.setOwnerId(7L);

        Event saved = eventRepository.saveAndFlush(draft);
        entityManager.clear();

        assertThat(saved.getDate()).isEqualTo(LocalDate.of(2026, 11, 13));
        assertThat(eventRepository.findPublicEvents()).extracting(Event::getId).doesNotContain(saved.getId());
        assertThat(eventRepository.findPublicById(saved.getId())).isEmpty();
    }
}
