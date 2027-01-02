<script setup lang="ts">
/**
 * Public event page (req 5 of #260, issue #287): everything a visitor needs to decide on an event
 * - poster, name, date, venue, city, the full description, the formatted price and availability -
 * reached without logging in; `GET /api/events/{id}` is the only call this screen makes (N2).
 *
 * Booking starts from here but never happens here: both entries link to routes that already carry
 * `requiresAuth`, so the existing guard asks a guest to log in exactly at booking start (5.3) and
 * returns them afterwards. A 404 from the catalogue - unknown, draft or cancelled id - answers
 * with the designed not-found panel instead of the raw problem (5.5), and on phones a sticky bar
 * keeps price and the main action within thumb reach (5.4).
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { ApiError, fetchEvent, type Event } from '../api/events'
import EmptyState from '../components/ui/EmptyState.vue'
import EventPoster from '../components/ui/EventPoster.vue'
import LoadingSkeleton from '../components/ui/LoadingSkeleton.vue'
import { formatEventDate, formatPln } from '../utils/format'

/** Shown for 5xx, unparseable bodies and network failures (N3); a 404 gets the not-found panel. */
const EVENT_UNAVAILABLE = 'Event details are temporarily unavailable, please try again later'

const route = useRoute()
const eventId = Number(route.params.eventId)

const event = ref<Event | null>(null)
const loading = ref(true)
const notFound = ref(false)
const loadError = ref<string | null>(null)

const seatsPath = computed(() => `/events/${eventId}/seats`)
const bookPath = computed(() => `/book/${eventId}`)

/** Optional fields the backend may leave blank; the layout must not show a label with no value (N8). */
const shownCity = computed(() => textOrNull(event.value?.city))
const shownDescription = computed(() => textOrNull(event.value?.description))

const availabilityText = computed(() => {
  const left = event.value?.availableTickets ?? 0
  if (left <= 0) {
    return 'Sold out'
  }
  return left === 1 ? '1 ticket available' : `${left} tickets available`
})

onMounted(async () => {
  try {
    event.value = await fetchEvent(eventId)
  } catch (reason: unknown) {
    if (reason instanceof ApiError && reason.status === 404) {
      notFound.value = true
    } else if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
      loadError.value = reason.detail
    } else {
      loadError.value = EVENT_UNAVAILABLE
    }
  } finally {
    loading.value = false
  }
})

function textOrNull(value: string | null | undefined): string | null {
  const trimmed = typeof value === 'string' ? value.trim() : ''
  return trimmed === '' ? null : trimmed
}
</script>

<template>
  <section class="event-detail">
    <LoadingSkeleton v-if="loading" :lines="4" label="Loading event" />

    <div v-else-if="notFound" class="event-not-found" data-testid="event-not-found">
      <EmptyState
        title="Event not found"
        description="This event does not exist, or it is not on sale anymore. The organizer may still be preparing it, or it has already been cancelled."
      >
        <RouterLink class="not-found-cta" to="/">Back to events</RouterLink>
      </EmptyState>
    </div>

    <p v-else-if="loadError !== null" class="load-error" role="alert">{{ loadError }}</p>

    <template v-else-if="event !== null">
      <EventPoster class="event-hero" :event-id="String(event.id)" :name="event.name" size="hero" />

      <h2 class="event-name">{{ event.name }}</h2>

      <dl class="event-facts">
        <dt>Date</dt>
        <dd class="event-date">{{ formatEventDate(event.date) }}</dd>
        <dt>Venue</dt>
        <dd class="event-venue">{{ event.venue }}</dd>
        <template v-if="shownCity !== null">
          <dt>City</dt>
          <dd class="event-city">{{ shownCity }}</dd>
        </template>
      </dl>

      <p v-if="shownDescription !== null" class="event-description">{{ shownDescription }}</p>

      <p class="event-price tabular-figures">{{ formatPln(event.price) }} per ticket</p>
      <p class="event-availability" :class="{ 'is-sold-out': availabilityText === 'Sold out' }">
        {{ availabilityText }}
      </p>

      <div class="event-actions">
        <RouterLink class="action-primary book-seats-link" :to="seatsPath">Choose seats</RouterLink>
        <RouterLink class="action-secondary book-count-link" :to="bookPath">
          Book by number of tickets
        </RouterLink>
      </div>
    </template>

    <div v-if="event !== null" class="booking-bar" data-testid="booking-bar">
      <span class="booking-bar-price tabular-figures">{{ formatPln(event.price) }}</span>
      <RouterLink class="booking-bar-action" :to="seatsPath">Choose seats</RouterLink>
    </div>
  </section>
</template>

<style scoped>
.event-detail {
  display: flex;
  flex-direction: column;
  gap: var(--space-l);
}

/*
 * Motion explains the decision (issue #313, 12.1 of #260): the poster settles into place in one
 * `--motion-base` beat while the shell brings the whole screen in, so arriving here from the list
 * reads as opening the event. The poster is the only thing that moves, it never hides an action
 * behind the animation and it adds no delay before one (12.2).
 */
.event-hero {
  animation: event-hero-in var(--motion-base) var(--easing-entrance);
  width: min(100%, var(--space-3xl) * 2.5);
}

@keyframes event-hero-in {
  from {
    opacity: 0;
    transform: scale(0.96);
  }
}

/* Reduced motion (12.3): the poster is shown at full size, immediately. */
@media (prefers-reduced-motion: reduce) {
  .event-hero {
    animation: none;
  }
}

.event-name {
  margin: 0;
}

.event-facts {
  display: grid;
  gap: var(--space-2xs) var(--space-m);
  grid-template-columns: auto 1fr;
  margin: 0;
}

.event-facts dt {
  color: var(--color-text-muted);
  font-weight: 600;
}

.event-facts dd {
  margin: 0;
}

.event-description {
  margin: 0;
  overflow-wrap: anywhere;
}

.event-price {
  color: var(--color-accent);
  font-family: var(--font-heading);
  font-size: 1.25rem;
  font-weight: 700;
  margin: 0;
}

.event-availability {
  color: var(--color-success);
  margin: 0;
}

.event-availability.is-sold-out {
  color: var(--color-text-muted);
}

.event-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-s);
}

/* Links carrying the kit's button look (BaseButton is a <button>; these must navigate). */
.action-primary,
.action-secondary {
  border-radius: var(--radius-s);
  box-shadow: var(--shadow-sm);
  font-weight: 600;
  padding: var(--space-xs) var(--space-m);
  text-decoration: none;
}

.action-primary {
  background-color: var(--color-accent);
  color: var(--color-background);
}

.action-primary:hover {
  filter: brightness(1.12);
}

.action-secondary {
  background-color: var(--color-surface-raised);
  border: 1px solid var(--color-border-control);
  color: var(--color-text);
}

.action-secondary:hover {
  filter: brightness(1.12);
}

.action-primary:focus-visible,
.action-secondary:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.load-error {
  color: var(--color-danger);
}

.not-found-cta {
  background-color: var(--color-accent);
  border-radius: var(--radius-s);
  color: var(--color-background);
  font-weight: 600;
  padding: var(--space-xs) var(--space-m);
  text-decoration: none;
}

.not-found-cta:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

/* Sticky purchase bar (5.4): hidden until the phone breakpoint makes the page actions awkward. */
.booking-bar {
  display: none;
}

@media (max-width: 40rem) {
  .event-detail {
    padding-bottom: var(--space-3xl);
  }

  .booking-bar {
    align-items: center;
    background-color: var(--color-surface);
    border-top: 1px solid var(--color-border-control);
    bottom: 0;
    box-shadow: var(--shadow-lg);
    display: flex;
    gap: var(--space-m);
    justify-content: space-between;
    left: 0;
    padding: var(--space-s) var(--space-m);
    position: fixed;
    right: 0;
    z-index: 10;
  }

  .booking-bar-price {
    color: var(--color-accent);
    font-family: var(--font-heading);
    font-weight: 700;
  }

  .booking-bar-action {
    background-color: var(--color-accent);
    border-radius: var(--radius-s);
    color: var(--color-background);
    font-weight: 600;
    padding: var(--space-xs) var(--space-m);
    text-decoration: none;
  }

  .booking-bar-action:focus-visible {
    outline: 3px solid var(--color-text);
    outline-offset: 2px;
  }
}

@media print {
  .booking-bar {
    display: none;
  }
}
</style>
