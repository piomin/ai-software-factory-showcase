<script setup lang="ts">
/**
 * The home catalogue (issue #286, req 4.1-4.4 of #260): the nearest upcoming event is featured as
 * a hero with a large poster and one main action; everything else sits in a poster grid. Cards and
 * hero sell with real data from `fetchEvents` - formatted date, city, venue, PLN price and the
 * remaining-ticket count - and an event that cannot be booked any more (sold out or finished)
 * never renders a booking action.
 *
 * The three designed states replace the old plain text: loading shows the kit skeleton, an error
 * is an Alert whose Retry re-triggers the same fetch (`loadEvents`), and an empty catalogue is an
 * EmptyState. The page column stays owned by the app shell (#279), so nothing here sets a page
 * `max-width`.
 */
import { computed } from 'vue'

import type { Event } from '../api/events'
import { formatEventDate, formatEventStatus, formatPln } from '../utils/format'
import Alert from './ui/Alert.vue'
import BaseButton from './ui/BaseButton.vue'
import EmptyState from './ui/EmptyState.vue'
import EventPoster from './ui/EventPoster.vue'
import LoadingSkeleton from './ui/LoadingSkeleton.vue'
import StatusBadge from './ui/StatusBadge.vue'

interface Props {
  events?: Event[]
  loading?: boolean
  error?: string | null
}

const props = defineProps<Props>()

const emit = defineEmits<{
  (e: 'retry'): void
}>()

/** Below this many remaining tickets the event is flagged as running low (Assumption 5 of #260). */
const LOW_AVAILABILITY_THRESHOLD = 20

/** Date-only `YYYY-MM-DD` for today on the UTC calendar, the same day basis `formatEventDate` uses. */
function todayKey(): string {
  return new Date().toISOString().slice(0, 10)
}

const sortedEvents = computed<Event[]>(() =>
  [...(props.events ?? [])].sort((a, b) => a.date.localeCompare(b.date)),
)

/** Nearest event that still runs; when none does (everything past or finished) there is no hero. */
const hero = computed<Event | null>(() => {
  const today = todayKey()
  return (
    sortedEvents.value.find((event) => event.status !== 'FINISHED' && event.date >= today) ?? null
  )
})

const gridEvents = computed<Event[]>(() =>
  hero.value === null ? sortedEvents.value : sortedEvents.value.filter((event) => event !== hero.value),
)

const hasEvents = computed(() => props.events !== undefined && props.events.length > 0)

function isSoldOut(event: Event): boolean {
  return event.availableTickets <= 0
}

function isLowAvailability(event: Event): boolean {
  return event.availableTickets > 0 && event.availableTickets < LOW_AVAILABILITY_THRESHOLD
}

function isFinished(event: Event): boolean {
  return event.status === 'FINISHED'
}

/** Bookable only while published, not finished and with tickets left; the negative case of #286. */
function isBookable(event: Event): boolean {
  return event.status === 'PUBLISHED' && !isSoldOut(event)
}

/** Machine-readable state on each card so tests and CSS can target the marking, not the prose. */
function availabilityState(event: Event): 'finished' | 'sold-out' | 'low' | 'ok' {
  if (isFinished(event)) {
    return 'finished'
  }
  if (isSoldOut(event)) {
    return 'sold-out'
  }
  return isLowAvailability(event) ? 'low' : 'ok'
}

function posterId(event: Event): string {
  return String(event.id)
}
</script>

<template>
  <div class="event-list">
    <h2>Events</h2>

    <LoadingSkeleton v-if="props.loading" class="list-loading" :lines="5" label="Loading events" />

    <div v-else-if="props.error" class="list-error">
      <Alert variant="danger">Error: {{ props.error }}</Alert>
      <BaseButton class="retry-button" variant="secondary" @click="emit('retry')">Retry</BaseButton>
    </div>

    <EmptyState
      v-else-if="!hasEvents"
      title="No events available"
      description="New shows are added regularly, so check back soon."
    />

    <template v-else>
      <section
        v-if="hero !== null"
        class="hero"
        data-testid="event-hero"
        :data-availability="availabilityState(hero)"
        aria-labelledby="hero-name"
      >
        <EventPoster class="hero-poster" :event-id="posterId(hero)" :name="hero.name" size="hero" />
        <div class="hero-body">
          <p class="hero-kicker">Next event</p>
          <h3 id="hero-name" class="hero-name">{{ hero.name }}</h3>
          <p class="hero-date tabular-figures">{{ formatEventDate(hero.date) }}</p>
          <p class="hero-place">{{ hero.venue }} · {{ hero.city }}</p>
          <p class="hero-price tabular-figures">{{ formatPln(hero.price) }}</p>
          <p class="hero-availability">
            <StatusBadge v-if="isFinished(hero)" :label="formatEventStatus(hero.status)" />
            <StatusBadge v-else-if="isSoldOut(hero)" label="Sold out" tone="danger" />
            <span v-else-if="isLowAvailability(hero)" class="low-availability">
              Only {{ hero.availableTickets }} tickets left
            </span>
            <span v-else>{{ hero.availableTickets }} tickets available</span>
          </p>
          <RouterLink v-if="isBookable(hero)" class="book-link hero-action" :to="`/book/${hero.id}`">Book</RouterLink>
          <RouterLink v-else class="event-link hero-action" :to="`/events/${hero.id}`">
            View event
          </RouterLink>
        </div>
      </section>

      <ul v-if="gridEvents.length > 0" class="event-grid">
        <li
          v-for="event in gridEvents"
          :key="event.id"
          class="event-card"
          :data-availability="availabilityState(event)"
        >
          <EventPoster :event-id="posterId(event)" :name="event.name" size="card" />
          <h3 class="event-name">
            <RouterLink class="event-link" :to="`/events/${event.id}`">{{ event.name }}</RouterLink>
          </h3>
          <p class="card-date tabular-figures">{{ formatEventDate(event.date) }}</p>
          <p class="card-venue">{{ event.venue }}</p>
          <p class="card-city">{{ event.city }}</p>
          <p class="card-price tabular-figures">{{ formatPln(event.price) }}</p>
          <p class="card-availability">
            <StatusBadge v-if="isFinished(event)" :label="formatEventStatus(event.status)" />
            <StatusBadge v-else-if="isSoldOut(event)" label="Sold out" tone="danger" />
            <span v-else-if="isLowAvailability(event)" class="low-availability">
              Only {{ event.availableTickets }} tickets left
            </span>
            <span v-else>{{ event.availableTickets }} tickets available</span>
          </p>
          <p v-if="isBookable(event)" class="card-actions">
            <RouterLink class="book-link" :to="`/book/${event.id}`">Book</RouterLink>
            <RouterLink class="seats-link" :to="`/events/${event.id}/seats`">Choose seats</RouterLink>
          </p>
        </li>
      </ul>
    </template>
  </div>
</template>

<style scoped>
.event-list {
  display: flex;
  flex-direction: column;
  gap: var(--space-l);
}

.event-list h2 {
  margin: 0;
}

.list-error {
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
}

.retry-button {
  align-self: flex-start;
}

.hero {
  background-color: var(--color-surface);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-l);
  box-shadow: var(--shadow-md);
  display: grid;
  gap: var(--space-l);
  padding: var(--space-l);
}

.hero-poster {
  width: min(100%, calc(var(--space-3xl) * 5));
}

.hero-body {
  display: flex;
  flex-direction: column;
  gap: var(--space-2xs);
}

.hero-kicker {
  color: var(--color-accent);
  font-family: var(--font-heading);
  letter-spacing: 0.08em;
  margin: 0;
  text-transform: uppercase;
}

.hero-name {
  font-size: 2rem;
  margin: 0;
}

.hero-date {
  color: var(--color-text);
  margin: 0;
}

.hero-place,
.hero-availability {
  color: var(--color-text-muted);
  margin: 0;
}

.hero-price {
  color: var(--color-text);
  font-size: 1.25rem;
  margin: 0;
}

.hero-action {
  align-self: flex-start;
  background-color: var(--color-accent);
  border: 1px solid var(--color-accent);
  border-radius: var(--radius-s);
  box-shadow: var(--shadow-sm);
  color: var(--color-background);
  font-weight: 600;
  margin-top: var(--space-xs);
  padding: var(--space-xs) var(--space-m);
  text-decoration: none;
}

.hero-action:hover {
  filter: brightness(1.12);
}

.hero-action:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.event-grid {
  display: grid;
  gap: var(--space-l);
  grid-template-columns: repeat(auto-fill, minmax(calc(var(--space-3xl) * 4), 1fr));
  list-style: none;
  margin: 0;
  padding: 0;
}

.event-card {
  background-color: var(--color-surface);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-m);
  box-shadow: var(--shadow-sm);
  display: flex;
  flex-direction: column;
  gap: var(--space-2xs);
  overflow: hidden;
  padding: 0 var(--space-m) var(--space-m);
}

.event-name {
  font-size: 1.125rem;
  margin: var(--space-xs) 0 0;
}

.event-name a,
.event-name a:visited {
  color: var(--color-text);
  text-decoration: none;
}

.event-name a:hover {
  color: var(--color-accent);
}

.event-name a:focus-visible {
  outline: 3px solid var(--color-accent);
  outline-offset: 2px;
}

.card-date,
.card-venue,
.card-city,
.card-availability {
  color: var(--color-text-muted);
  margin: 0;
}

.card-price {
  color: var(--color-text);
  font-size: 1.125rem;
  margin: var(--space-2xs) 0 0;
}

.low-availability {
  color: var(--color-danger);
}

.card-actions {
  display: flex;
  gap: var(--space-m);
  margin: var(--space-xs) 0 0;
}

.card-actions a {
  color: var(--color-accent);
  font-weight: 600;
}

.card-actions a.book-link {
  text-decoration: none;
}

.card-actions a:focus-visible {
  outline: 3px solid var(--color-accent);
  outline-offset: 2px;
}

@media (min-width: 48rem) {
  .hero {
    grid-template-columns: calc(var(--space-3xl) * 5) 1fr;
    align-items: start;
  }
}
</style>
