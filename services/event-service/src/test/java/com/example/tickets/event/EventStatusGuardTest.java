package com.example.tickets.event;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The transition table of {@link EventStatusGuard} in isolation (issue #163, req 3.3-3.6): every
 * allowed source status passes, every other pair is rejected naming both the status the event is in
 * and the status the caller asked for, and the only rejection the guard must not answer on its own -
 * {@code CANCELLED -> CANCELLED} - is still rejected here because the idempotency of cancelling an
 * already cancelled event belongs to the cancel endpoint, not to the guard.
 */
class EventStatusGuardTest {

    private final EventStatusGuard guard = new EventStatusGuard();

    @Test
    void publish_draftIsAllowed() {
        assertThatCode(() -> guard.requirePublishAllowed(event(EventStatus.DRAFT)))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "publish from {0} is rejected")
    @EnumSource(value = EventStatus.class, names = {"PUBLISHED", "CANCELLED", "FINISHED"})
    void publish_fromAnyOtherStatus_isRejectedNamingCurrentAndRequestedStatus(EventStatus current) {
        IllegalEventTransitionException ex = catchTransition(() -> guard.requirePublishAllowed(event(current)));

        assertThat(ex.getCurrentStatus()).isEqualTo(current);
        assertThat(ex.getRequestedStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(ex.getMessage())
                .contains("PUBLISH")
                .contains("status " + current)
                .contains("only DRAFT events can be published");
    }

    @Test
    void publish_ofACancelledEvent_namesBothStatusesInTheMessage() {
        IllegalEventTransitionException ex =
                catchTransition(() -> guard.requirePublishAllowed(event(EventStatus.CANCELLED)));

        assertThat(ex.getMessage()).contains("from status CANCELLED to PUBLISHED");
    }

    @Test
    void cancel_publishedIsAllowed() {
        assertThatCode(() -> guard.requireCancelAllowed(event(EventStatus.PUBLISHED)))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "cancel from {0} is rejected")
    @EnumSource(value = EventStatus.class, names = {"DRAFT", "FINISHED", "CANCELLED"})
    void cancel_fromAnyOtherStatus_isRejectedNamingCurrentAndRequestedStatus(EventStatus current) {
        IllegalEventTransitionException ex = catchTransition(() -> guard.requireCancelAllowed(event(current)));

        assertThat(ex.getCurrentStatus()).isEqualTo(current);
        assertThat(ex.getRequestedStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(ex.getMessage())
                .contains("CANCEL")
                .contains("status " + current)
                .contains("only PUBLISHED events can be cancelled");
    }

    @Test
    void cancel_ofADraftEvent_namesBothStatusesInTheMessage() {
        IllegalEventTransitionException ex =
                catchTransition(() -> guard.requireCancelAllowed(event(EventStatus.DRAFT)));

        assertThat(ex.getMessage()).contains("from status DRAFT to CANCELLED");
    }

    @ParameterizedTest(name = "edit from {0} is allowed")
    @EnumSource(value = EventStatus.class, names = {"DRAFT", "PUBLISHED"})
    void edit_fromDraftOrPublishedIsAllowed(EventStatus current) {
        assertThatCode(() -> guard.requireEditAllowed(event(current))).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "edit from {0} is rejected")
    @EnumSource(value = EventStatus.class, names = {"CANCELLED", "FINISHED"})
    void edit_fromCancelledOrFinished_isRejectedNamingCurrentAndRequestedStatus(EventStatus current) {
        IllegalEventTransitionException ex = catchTransition(() -> guard.requireEditAllowed(event(current)));

        assertThat(ex.getCurrentStatus()).isEqualTo(current);
        assertThat(ex.getRequestedStatus()).isEqualTo(current);
        assertThat(ex.getMessage())
                .contains("EDIT")
                .contains("status " + current)
                .contains("only DRAFT or PUBLISHED events can be edited");
    }

    @ParameterizedTest(name = "delete of {0} is allowed")
    @EnumSource(value = EventStatus.class, names = {"DRAFT"})
    void delete_draftIsAllowed(EventStatus current) {
        assertThatCode(() -> guard.requireDeleteAllowed(event(current))).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "delete of {0} is rejected")
    @EnumSource(value = EventStatus.class, names = {"PUBLISHED", "CANCELLED", "FINISHED"})
    void delete_ofAnythingButADraft_isRejectedNamingTheCurrentStatus(EventStatus current) {
        IllegalEventTransitionException ex = catchTransition(() -> guard.requireDeleteAllowed(event(current)));

        assertThat(ex.getCurrentStatus()).isEqualTo(current);
        assertThat(ex.getRequestedStatus()).as("a deleted event has no resulting status").isNull();
        assertThat(ex.getMessage())
                .contains("DELETE")
                .contains("status " + current)
                .contains("only DRAFT events can be deleted");
    }

    @Test
    void require_noStatusOnTheEvent_isRejectedForEveryAction() {
        Event unknown = event(null);

        assertThatThrownBy(() -> guard.requirePublishAllowed(unknown))
                .isInstanceOfSatisfying(IllegalEventTransitionException.class, ex -> {
                    assertThat(ex.getCurrentStatus()).isNull();
                    assertThat(ex.getMessage()).contains("an unknown status");
                });
        assertThatThrownBy(() -> guard.requireCancelAllowed(unknown))
                .isInstanceOf(IllegalEventTransitionException.class);
        assertThatThrownBy(() -> guard.requireEditAllowed(unknown))
                .isInstanceOf(IllegalEventTransitionException.class);
        assertThatThrownBy(() -> guard.requireDeleteAllowed(unknown))
                .isInstanceOf(IllegalEventTransitionException.class);
    }

    private static Event event(EventStatus status) {
        Event event = new Event();
        event.setName("Guard Fest");
        event.setVenue("Arena");
        event.setStartsAt(LocalDateTime.of(2026, 5, 20, 19, 0));
        event.setStatus(status);
        return event;
    }

    private static IllegalEventTransitionException catchTransition(ThrowingCallable action) {
        return catchThrowableOfType(action, IllegalEventTransitionException.class);
    }
}
