<script setup lang="ts">
/**
 * Reservation screen (req 3.2): shows the event being booked, asks for a ticket count between 1 and
 * 10 and places the reservation for the signed-in customer. The owner is never typed in - the
 * gateway derives it from the Bearer token - so a 401 from the booking call is handled by the
 * global handler that sends the user to the login screen with this page as redirect target (6.5).
 */
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { ApiError, createBooking, type Booking } from '../api/bookings'
import { fetchEvent, type Event } from '../api/events'
import { formatPln } from '../utils/formatPrice'

const MIN_TICKETS = 1
const MAX_TICKETS = 10

/** Shown for 5xx, unparseable bodies and network failures (N3). */
const BOOKING_UNAVAILABLE = 'Booking is temporarily unavailable, please try again later'
const EVENT_UNAVAILABLE = 'Event details are temporarily unavailable, please try again later'

const route = useRoute()
const eventId = Number(route.params.eventId)

const event = ref<Event | null>(null)
const loading = ref(true)
const loadError = ref<string | null>(null)

const tickets = ref(String(MIN_TICKETS))
const ticketsError = ref<string | null>(null)
const submitting = ref(false)
const submitError = ref<string | null>(null)
const created = ref<Booking | null>(null)

onMounted(async () => {
  loading.value = true
  try {
    event.value = await fetchEvent(eventId)
  } catch (reason: unknown) {
    loadError.value = messageOf(reason, EVENT_UNAVAILABLE)
  } finally {
    loading.value = false
  }
})

async function onSubmit(): Promise<void> {
  ticketsError.value = null
  submitError.value = null
  const count = Number(tickets.value)
  if (!Number.isInteger(count) || count < MIN_TICKETS || count > MAX_TICKETS) {
    ticketsError.value = `Choose between ${MIN_TICKETS} and ${MAX_TICKETS} tickets`
    return
  }
  submitting.value = true
  try {
    created.value = await createBooking({ eventId, tickets: count })
  } catch (reason: unknown) {
    submitError.value = messageOf(reason, BOOKING_UNAVAILABLE)
  } finally {
    submitting.value = false
  }
}

function messageOf(reason: unknown, unavailable: string): string {
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return unavailable
}
</script>

<template>
  <section class="book-event">
    <h2>Book tickets</h2>

    <p v-if="loading" class="loading">Loading event...</p>
    <p v-else-if="loadError" class="error load-error">{{ loadError }}</p>

    <template v-else-if="event">
      <dl class="event-summary">
        <dt>Event</dt>
        <dd class="event-name">{{ event.name }}</dd>
        <dt>Venue</dt>
        <dd class="event-venue">{{ event.venue }}</dd>
        <dt>Date</dt>
        <dd class="event-date">{{ event.date }}</dd>
        <dt>Price per ticket</dt>
        <dd class="event-price">{{ formatPln(event.price) }}</dd>
        <dt>Available</dt>
        <dd class="event-available">{{ event.availableTickets }} tickets</dd>
      </dl>

      <form v-if="created === null" class="booking-form" novalidate @submit.prevent="onSubmit">
        <label for="tickets">Tickets</label>
        <input
          id="tickets"
          v-model="tickets"
          name="tickets"
          type="number"
          :min="MIN_TICKETS"
          :max="MAX_TICKETS"
          inputmode="numeric"
        />
        <p v-if="ticketsError" class="error tickets-error">{{ ticketsError }}</p>
        <p v-if="submitError" class="error submit-error" role="alert">{{ submitError }}</p>
        <button type="submit" class="confirm" :disabled="submitting">Book</button>
      </form>

      <section v-else class="confirmation">
        <h3>Reservation placed</h3>
        <dl>
          <dt>Status</dt>
          <dd class="booking-status">{{ created.status }}</dd>
          <dt>Tickets</dt>
          <dd class="booking-tickets">{{ created.tickets }}</dd>
          <dt>Amount</dt>
          <dd class="booking-amount">{{ formatPln(created.amount) }}</dd>
        </dl>
        <RouterLink class="reservation-link" :to="`/my-reservations/${created.id}`">View reservation</RouterLink>
      </section>
    </template>
  </section>
</template>

<style scoped>
.book-event {
  max-width: 480px;
  margin: 0 auto;
}

.event-summary {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 0.25rem 1rem;
  margin-bottom: 1.5rem;
}

.event-summary dt {
  font-weight: 600;
}

.event-summary dd {
  margin: 0;
}

.booking-form {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
}

.confirmation {
  padding: 1rem;
  border: 1px solid #1b7f3a;
  border-radius: 4px;
}

.confirmation dl {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 0.25rem 1rem;
}

.confirmation dd {
  margin: 0;
}

.error {
  color: #b00020;
}
</style>
