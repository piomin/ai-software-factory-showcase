<script setup lang="ts">
/**
 * Reservations screen (req 4.2/4.3, ticket-stub list per req 7.6 of #260): the bookings of the
 * signed-in customer, in the order the booking-service returns them (newest first) - never
 * re-sorted here, the server owns the order. Each reservation is a `TicketStub` with a poster
 * thumbnail, event name and day, seats, amount, a `StatusBadge` and exactly one next action:
 * pay an unpaid reservation, open the tickets of a confirmed one, or just view the rest.
 * Names are resolved through the event API and a row that cannot be resolved falls back to
 * `Event #<id>` so a lookup failure never blanks the list.
 * Seat-based bookings list their seats (sector, row and number) instead of the ticket count;
 * bookings created before seat selection keep showing it and never render an empty seat cell.
 * The three screen states come from the UI kit: a `LoadingSkeleton` while fetching, the kit
 * `LoadError` whose `Try again` button repeats the very same fetch (#324, no button for a 4xx a
 * repeated call cannot change), and an `EmptyState` for a customer without reservations - no
 * hand-rolled loading or error text.
 */
import { onMounted, ref } from 'vue'

import { ApiError, fetchMyBookings, type Booking, type SeatOnBooking } from '../api/bookings'
import { fetchEvents, type Event } from '../api/events'
import { isRetryableError } from '../api/http'
import EmptyState from '../components/ui/EmptyState.vue'
import EventPoster from '../components/ui/EventPoster.vue'
import LoadError from '../components/ui/LoadError.vue'
import LoadingSkeleton from '../components/ui/LoadingSkeleton.vue'
import StatusBadge from '../components/ui/StatusBadge.vue'
import TicketStub from '../components/ui/TicketStub.vue'
import { formatEventDate, formatPln } from '../utils/format'

/** Shown for 5xx, unparseable bodies and network failures (N3). */
const RESERVATIONS_UNAVAILABLE = 'Your reservations are temporarily unavailable, please try again later'

const bookings = ref<Booking[]>([])
const eventsById = ref<Record<number, Event>>({})
const loading = ref(true)
const loadError = ref<string | null>(null)
/** Whether the last failure was a 5xx or a network failure, the only ones worth a `Try again`. */
const loadRetryable = ref(true)

onMounted(loadReservations)

/** Fetches bookings and the event map; also the retry target so `Try again` never drifts. */
async function loadReservations(): Promise<void> {
  loading.value = true
  loadError.value = null
  try {
    const [loaded, events] = await Promise.all([fetchMyBookings(), loadEvents()])
    bookings.value = loaded
    eventsById.value = events
  } catch (reason: unknown) {
    loadRetryable.value = isRetryableError(reason)
    loadError.value = messageOf(reason)
  } finally {
    loading.value = false
  }
}

async function loadEvents(): Promise<Record<number, Event>> {
  try {
    const events = await fetchEvents()
    return Object.fromEntries(events.map((event) => [event.id, event]))
  } catch {
    return {}
  }
}

function eventName(eventId: number): string {
  return eventsById.value[eventId]?.name ?? `Event #${eventId}`
}

/** The event day through the shared formatter; unknown events render the shared missing text. */
function eventDate(eventId: number): string {
  return formatEventDate(eventsById.value[eventId]?.date)
}

function seatsOf(booking: Booking): SeatOnBooking[] {
  return booking.seats ?? []
}

function hasSeats(booking: Booking): boolean {
  return seatsOf(booking).length > 0
}

/** The one thing the customer can usefully do with this reservation right now (req 7.6). */
function actionOf(booking: Booking): { label: string; to: string } {
  if (booking.status === 'PENDING_PAYMENT') {
    return { label: 'Pay', to: `/my-reservations/${booking.id}` }
  }
  if (booking.status === 'CONFIRMED') {
    return { label: 'Open tickets', to: `/my-reservations/${booking.id}/tickets` }
  }
  return { label: 'View', to: `/my-reservations/${booking.id}` }
}

function messageOf(reason: unknown): string {
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return RESERVATIONS_UNAVAILABLE
}
</script>

<template>
  <section class="my-reservations">
    <h2>My reservations</h2>

    <LoadingSkeleton v-if="loading" class="list-loading" :lines="4" label="Loading reservations" />
    <LoadError
      v-else-if="loadError !== null"
      :message="loadError"
      :retryable="loadRetryable"
      @retry="loadReservations"
    />
    <EmptyState v-else-if="bookings.length === 0" class="empty" title="You have no reservations yet." />

    <ul v-else class="booking-list">
      <li v-for="booking in bookings" :key="booking.id" class="booking-row">
        <TicketStub orientation="horizontal">
          <div class="ticket-head">
            <EventPoster :event-id="String(booking.eventId)" :name="eventName(booking.eventId)" size="thumbnail" />
            <div class="ticket-summary">
              <h3 class="event-name">{{ eventName(booking.eventId) }}</h3>
              <p class="booking-date">{{ eventDate(booking.eventId) }}</p>
              <p v-if="hasSeats(booking)" class="booking-seats">
                <span v-for="seat in seatsOf(booking)" :key="seat.seatId" class="booking-seat">
                  {{ seat.sectorName }}, Row {{ seat.row }}, Seat {{ seat.number }}
                </span>
              </p>
              <p v-else class="tickets">{{ booking.tickets }}</p>
            </div>
          </div>

          <template #stub>
            <p class="booking-amount">{{ formatPln(booking.amount) }}</p>
            <p class="stub-status">
              <StatusBadge class="status" :status="booking.status" />
            </p>
            <RouterLink
              class="next-action"
              :class="booking.status === 'PENDING_PAYMENT' ? 'pay-link' : booking.status === 'CONFIRMED' ? 'tickets-link' : 'view-link'"
              :to="actionOf(booking).to"
            >{{ actionOf(booking).label }}</RouterLink>
          </template>
        </TicketStub>
      </li>
    </ul>
  </section>
</template>

<style scoped>
/* The shell (#279) sizes the column from route meta, so no page max-width here. */
.booking-list {
  display: flex;
  flex-direction: column;
  gap: var(--space-m);
  list-style: none;
  margin: 0;
  padding: 0;
}

.ticket-head {
  align-items: center;
  display: flex;
  gap: var(--space-s);
}

.event-name {
  font-family: var(--font-heading);
  margin: 0;
}

.booking-date {
  margin: var(--space-2xs) 0 0;
}

.booking-seats {
  margin: var(--space-2xs) 0 0;
}

.booking-seat {
  display: block;
  white-space: nowrap;
}

.booking-seat + .booking-seat {
  margin-top: var(--space-3xs);
}

.tickets {
  margin: var(--space-2xs) 0 0;
}

.booking-amount {
  font-size: 1.125rem;
  font-variant-numeric: tabular-nums;
  font-weight: 700;
  margin: 0;
}

.stub-status {
  margin: var(--space-2xs) 0 0;
}

.next-action {
  display: inline-block;
  margin-top: var(--space-s);
}
</style>
