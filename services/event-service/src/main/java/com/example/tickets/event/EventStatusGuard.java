package com.example.tickets.event;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The one place that decides which lifecycle action is allowed while an event is in which status
 * (issue #163, req 3.3-3.6). Every organizer lifecycle endpoint has to go through it, so publish,
 * cancel, edit and delete can never drift into each carrying their own half of the rules:
 *
 * <ul>
 *   <li>publish: {@code DRAFT -> PUBLISHED} (a further rule of {@link EventService} requires the
 *       start to be in the future);</li>
 *   <li>cancel: {@code PUBLISHED -> CANCELLED} only, judged on the status the event reports - so an
 *       event that already took place counts as {@code FINISHED} here as well - and cancelling an
 *       already cancelled event is answered idempotently by the cancel endpoint itself, never by this
 *       guard;</li>
 *   <li>edit: an event may be changed while it is {@code DRAFT} or {@code PUBLISHED}, and the edit
 *       keeps its status;</li>
 *   <li>delete: only a {@code DRAFT} event is deletable, anything a customer may have seen has to
 *       stay.</li>
 * </ul>
 *
 * Anything outside the table is an {@link IllegalEventTransitionException}, answered 409. Every
 * organizer lifecycle endpoint - publish (#163), edit and delete (#168) and cancel (#174) - calls the
 * matching method below rather than re-checking the status itself.
 */
@Component
class EventStatusGuard {

    enum Action {

        PUBLISH("published"),
        CANCEL("cancelled"),
        EDIT("edited"),
        DELETE("deleted");

        private final String pastParticiple;

        Action(String pastParticiple) {
            this.pastParticiple = pastParticiple;
        }
    }

    /**
     * The transition table: every action mapped to the statuses it is allowed to start from. Statuses
     * missing here are rejected, which is what makes {@code FINISHED} non-actionable without an extra
     * entry per action.
     */
    private static final Map<Action, Set<EventStatus>> ALLOWED_FROM = allowedFrom();

    /**
     * The status an action produces. Only actions that end in a status have an entry: a deleted event
     * has none, and editing keeps the status the event already has.
     */
    private static final Map<Action, EventStatus> RESULTING_STATUS = Map.of(
            Action.PUBLISH, EventStatus.PUBLISHED,
            Action.CANCEL, EventStatus.CANCELLED);

    private static Map<Action, Set<EventStatus>> allowedFrom() {
        Map<Action, Set<EventStatus>> table = new EnumMap<>(Action.class);
        table.put(Action.PUBLISH, EnumSet.of(EventStatus.DRAFT));
        table.put(Action.CANCEL, EnumSet.of(EventStatus.PUBLISHED));
        table.put(Action.EDIT, EnumSet.of(EventStatus.DRAFT, EventStatus.PUBLISHED));
        table.put(Action.DELETE, EnumSet.of(EventStatus.DRAFT));
        return Map.copyOf(table);
    }

    void requirePublishAllowed(Event event) {
        require(event, Action.PUBLISH);
    }

    /**
     * Cancelling is the one action judged on the status the event reports to its readers rather than the
     * stored one (issue #174, req 5.1): a {@code PUBLISHED} event whose start has already passed reports
     * {@link EventStatus#FINISHED} without any job writing that change, and an event that took place is
     * not something an organizer can call off any more - its reservations are settled on the finish path.
     * An already {@code CANCELLED} event never reaches this method: the cancel endpoint answers that call
     * idempotently itself.
     */
    void requireCancelAllowed(Event event, Clock clock) {
        requireAllowed(event.reportedStatus(clock), Action.CANCEL);
    }

    void requireEditAllowed(Event event) {
        require(event, Action.EDIT);
    }

    void requireDeleteAllowed(Event event) {
        require(event, Action.DELETE);
    }

    private void require(Event event, Action action) {
        requireAllowed(event.getStatus(), action);
    }

    private void requireAllowed(EventStatus current, Action action) {
        if (current != null && ALLOWED_FROM.get(action).contains(current)) {
            return;
        }
        EventStatus requested = resultingStatus(action, current);
        throw new IllegalEventTransitionException(current, requested, rejectMessage(action, current, requested));
    }

    /**
     * An edit requests exactly the status the event is in - it may change the event but not its
     * lifecycle state - so a rejected edit still names a requested status.
     */
    private static EventStatus resultingStatus(Action action, EventStatus current) {
        if (action == Action.EDIT) {
            return current;
        }
        return RESULTING_STATUS.get(action);
    }

    private static String rejectMessage(Action action, EventStatus current, EventStatus requested) {
        String from = current == null ? "an unknown status" : "status " + current;
        String to = requested == null || requested == current ? "" : " to " + requested;
        String allowed = ALLOWED_FROM.get(action).stream()
                .map(Enum::name)
                .collect(Collectors.joining(" or "));
        return "Transition " + action + " from " + from + to + " is not allowed; only "
                + allowed + " events can be " + action.pastParticiple;
    }
}
