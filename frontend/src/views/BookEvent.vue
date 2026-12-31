<script setup lang="ts">
/**
 * Reservation screen (req 3.2, 6.6): shows the event being booked and asks for a ticket count between
 * 1 and 10 through a stepper - minus and plus buttons around the number field, disabled at the bounds -
 * and shows the price total before the customer confirms. The count is clamped to 1-10 on every step,
 * so the field can never carry an amount the booking endpoint would reject. The owner is never typed
 * in - the gateway derives it from the Bearer token - so a 401 from the booking call is handled by the
 * global handler that sends the user to the login screen with this page as redirect target (6.5).
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import BaseButton from '../components/ui/BaseButton.vue'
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

/** The typed count as an integer, or `null` while the field holds nothing usable (blank, half, junk). */
const typedCount = computed<number | null>(() => {
  // A number input hands v-model a number as soon as the value parses, so normalise before reading.
  const raw = String(tickets.value ?? '').trim()
  const value = Number(raw)
  return raw !== '' && Number.isInteger(value) ? value : null
})

/** Where the stepper stands: an unusable field is treated as the smallest allowed count. */
const stepperCount = computed(() => typedCount.value ?? MIN_TICKETS)
const canDecrease = computed(() => stepperCount.value > MIN_TICKETS)
const canIncrease = computed(() => stepperCount.value < MAX_TICKETS)

/** Price to expect before confirming; only for a count the endpoint would accept. */
const formTotal = computed<number | null>(() => {
  const count = typedCount.value
  if (event.value === null || count === null || count < MIN_TICKETS || count > MAX_TICKETS) {
    return null
  }
  return event.value.price * count
})

function step(delta: number): void {
  const next = typedCount.value === null ? MIN_TICKETS : stepperCount.value + delta
  tickets.value = String(Math.min(MAX_TICKETS, Math.max(MIN_TICKETS, next)))
  ticketsError.value = null
}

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
        <div class="stepper">
          <BaseButton
            class="step-decrease"
            variant="secondary"
            aria-label="Fewer tickets"
            :disabled="!canDecrease"
            @click="step(-1)"
          >
            &minus;
          </BaseButton>
          <input
            id="tickets"
            v-model="tickets"
            class="tickets"
            name="tickets"
            type="number"
            :min="MIN_TICKETS"
            :max="MAX_TICKETS"
            inputmode="numeric"
          />
          <BaseButton
            class="step-increase"
            variant="secondary"
            aria-label="More tickets"
            :disabled="!canIncrease"
            @click="step(1)"
          >
            +
          </BaseButton>
        </div>
        <p v-if="ticketsError" class="error tickets-error">{{ ticketsError }}</p>
        <p v-if="formTotal !== null" class="form-total tabular-figures">Total: {{ formatPln(formTotal) }}</p>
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
/* The shell owns the page width (route meta layout: narrow), so the view sets none (#279). */
.event-summary {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: var(--space-2xs) var(--space-m);
  margin-bottom: var(--space-l);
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
  gap: var(--space-xs);
}

/* 6.6: the count is stepped with the kit's button around a narrow number field. */
.stepper {
  align-items: stretch;
  display: flex;
  gap: var(--space-xs);
}

.stepper .tickets {
  background-color: var(--color-surface-raised);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-s);
  box-shadow: var(--shadow-sm);
  color: var(--color-text);
  flex: 0 0 auto;
  font-family: var(--font-body);
  font-size: 1rem;
  min-width: 6ch;
  padding: var(--space-xs) var(--space-2xs);
  text-align: center;
}

.stepper .step-decrease,
.stepper .step-increase {
  flex: 0 0 auto;
  font-size: 1.25rem;
  min-width: 2.75rem;
}

.form-total {
  color: var(--color-text);
  font-weight: 600;
  margin: 0;
}

.confirmation {
  border: 1px solid var(--color-success);
  border-radius: var(--radius-s);
  padding: var(--space-m);
}

.confirmation dl {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: var(--space-2xs) var(--space-m);
}

.confirmation dd {
  margin: 0;
}

.error {
  color: var(--color-danger);
}
</style>
