<script setup lang="ts">
/**
 * Details of a single reservation (req 4.3). Booked seats (sector, row and number) are shown for
 * seat-based bookings (req 4.5/6.5); bookings created before seat selection keep the legacy
 * ticket-count line. The booking-service answers an id owned by another customer, a legacy
 * owner-less id and an unknown id with the very same 404, and 401 when the
 * identity behind the token is gone - so both are rendered as "not found" here and never reveal
 * that the id exists (req 3.4).
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { ApiError, fetchBooking, type Booking, type SeatOnBooking } from '../api/bookings'
import { fetchEvent } from '../api/events'
import { formatPln } from '../utils/formatPrice'

const NOT_FOUND_MESSAGE = 'We couldn\'t find that reservation'
/** Shown for 5xx, unparseable bodies and network failures (N3). */
const DETAILS_UNAVAILABLE = 'Reservation details are temporarily unavailable, please try again later'

const route = useRoute()
const bookingId = Number(route.params.id)

const booking = ref<Booking | null>(null)
const eventName = ref('')
const loading = ref(true)
const errorMessage = ref<string | null>(null)

const seats = computed<SeatOnBooking[]>(() => booking.value?.seats ?? [])
const hasSeats = computed(() => seats.value.length > 0)

onMounted(async () => {
  loading.value = true
  try {
    const loaded = await fetchBooking(bookingId)
    booking.value = loaded
    eventName.value = await loadEventName(loaded.eventId)
  } catch (reason: unknown) {
    errorMessage.value = messageOf(reason)
  } finally {
    loading.value = false
  }
})

async function loadEventName(eventId: number): Promise<string> {
  try {
    return (await fetchEvent(eventId)).name
  } catch {
    return `Event #${eventId}`
  }
}

function messageOf(reason: unknown): string {
  if (reason instanceof ApiError && (reason.status === 401 || reason.status === 404)) {
    return NOT_FOUND_MESSAGE
  }
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return DETAILS_UNAVAILABLE
}
</script>

<template>
  <section class="booking-details">
    <h2>Reservation</h2>

    <p v-if="loading" class="loading">Loading reservation...</p>
    <p v-else-if="errorMessage" class="error load-error" role="alert">{{ errorMessage }}</p>

    <template v-else-if="booking">
      <dl class="reservation-details">
        <dt>Reservation number</dt>
        <dd class="booking-id">{{ booking.id }}</dd>
        <dt>Event</dt>
        <dd class="event-name">{{ eventName }}</dd>
        <template v-if="hasSeats">
          <dt>Seats</dt>
          <dd>
            <ul class="booking-seats">
              <li v-for="seat in seats" :key="seat.seatId" class="booking-seat">
                <span class="booking-seat-sector">{{ seat.sectorName }}</span>
                <span class="booking-seat-row">Row {{ seat.row }}</span>
                <span class="booking-seat-number">Seat {{ seat.number }}</span>
              </li>
            </ul>
          </dd>
        </template>
        <template v-else>
          <dt>Tickets</dt>
          <dd class="booking-tickets">{{ booking.tickets }}</dd>
        </template>
        <dt>Status</dt>
        <dd class="booking-status">{{ booking.status }}</dd>
        <dt>Amount</dt>
        <dd class="booking-amount">{{ formatPln(booking.amount) }}</dd>
        <dt>Pay by</dt>
        <dd class="booking-expires">{{ booking.expiresAt ?? '-' }}</dd>
      </dl>
      <RouterLink class="back-link" to="/my-reservations">Back to my reservations</RouterLink>
    </template>
  </section>
</template>

<style scoped>
.booking-details {
  max-width: 480px;
  margin: 0 auto;
}

.reservation-details {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 0.25rem 1rem;
  margin-bottom: 1.5rem;
}

.reservation-details dt {
  font-weight: 600;
}

.reservation-details dd {
  margin: 0;
}

.booking-seats {
  list-style: none;
  padding: 0;
  margin: 0;
}

.booking-seat {
  display: flex;
  gap: 0.75rem;
}

.error {
  color: #b00020;
}
</style>
