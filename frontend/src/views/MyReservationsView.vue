<script setup lang="ts">
/**
 * Reservations screen (req 4.2/4.3): the bookings of the signed-in customer, in the order the
 * booking-service returns them (newest first) - never re-sorted here, the server owns the order.
 * Each row links to the details page. Names are resolved through the event API and a row that
 * cannot be resolved falls back to `Event #<id>` so a lookup failure never blanks the list.
 * Seat-based bookings list their seats (sector, row and number) instead of the ticket count;
 * bookings created before seat selection keep showing it and never render an empty seat cell.
 */
import { onMounted, ref } from 'vue'

import { ApiError, fetchMyBookings, type Booking, type SeatOnBooking } from '../api/bookings'
import { fetchEvents } from '../api/events'

/** Shown for 5xx, unparseable bodies and network failures (N3). */
const RESERVATIONS_UNAVAILABLE = 'Your reservations are temporarily unavailable, please try again later'

const bookings = ref<Booking[]>([])
const eventNames = ref<Record<number, string>>({})
const loading = ref(true)
const loadError = ref<string | null>(null)

onMounted(async () => {
  loading.value = true
  try {
    const [loaded, names] = await Promise.all([fetchMyBookings(), loadEventNames()])
    bookings.value = loaded
    eventNames.value = names
  } catch (reason: unknown) {
    loadError.value = messageOf(reason)
  } finally {
    loading.value = false
  }
})

async function loadEventNames(): Promise<Record<number, string>> {
  try {
    const events = await fetchEvents()
    return Object.fromEntries(events.map((event) => [event.id, event.name]))
  } catch {
    return {}
  }
}

function eventName(eventId: number): string {
  return eventNames.value[eventId] ?? `Event #${eventId}`
}

function seatsOf(booking: Booking): SeatOnBooking[] {
  return booking.seats ?? []
}

function hasSeats(booking: Booking): boolean {
  return seatsOf(booking).length > 0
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

    <p v-if="loading" class="loading">Loading reservations...</p>
    <p v-else-if="loadError" class="error load-error" role="alert">{{ loadError }}</p>
    <p v-else-if="bookings.length === 0" class="empty">You have no reservations yet.</p>

    <table v-else class="booking-table">
      <thead>
        <tr>
          <th>Event</th>
          <th>Tickets</th>
          <th>Status</th>
          <th>Details</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="booking in bookings" :key="booking.id" class="booking-row">
          <td class="event-name">{{ eventName(booking.eventId) }}</td>
          <td class="tickets">
            <template v-if="hasSeats(booking)">
              <span v-for="seat in seatsOf(booking)" :key="seat.seatId" class="booking-seat">
                {{ seat.sectorName }}, Row {{ seat.row }}, Seat {{ seat.number }}
              </span>
            </template>
            <template v-else>{{ booking.tickets }}</template>
          </td>
          <td class="status">{{ booking.status }}</td>
          <td>
            <RouterLink class="details-link" :to="`/my-reservations/${booking.id}`">View</RouterLink>
            <RouterLink
              v-if="booking.status === 'CONFIRMED'"
              class="tickets-link"
              :to="`/my-reservations/${booking.id}/tickets`"
            >Tickets</RouterLink>
          </td>
        </tr>
      </tbody>
    </table>
  </section>
</template>

<style scoped>
.my-reservations {
  max-width: 720px;
  margin: 0 auto;
}

.booking-table {
  width: 100%;
  border-collapse: collapse;
}

.booking-table th,
.booking-table td {
  text-align: left;
  padding: 0.5rem;
  border-bottom: 1px solid #ddd;
}

.booking-seat {
  display: block;
  white-space: nowrap;
}

.booking-seat + .booking-seat {
  margin-top: 0.15rem;
}

.error {
  color: #b00020;
}
</style>
