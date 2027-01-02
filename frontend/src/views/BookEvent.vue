<script setup lang="ts">
/**
 * Reservation screen (req 3.2, 6.6, #319): "Book without choosing seats" - shows the event being
 * booked and asks for a ticket count through a stepper (minus and plus buttons around a typeable
 * number field, disabled at the bounds) and shows the running total before the customer confirms.
 * The count is clamped to 1-10 and never above the event's remaining availability; when the clamp
 * comes from availability the reason is named ("Only 3 tickets left"), and at zero tickets left the
 * confirm button is disabled with that reason visible. The owner is never typed in - the gateway
 * derives it from the Bearer token - so a 401 from the booking call is handled by the global handler
 * that sends the user to the login screen with this page as redirect target (6.5). A link points at
 * the seat map for customers who want to pick their own seats.
 *
 * A 5xx or network failure while loading the event renders the kit `LoadError` with `Try again`
 * (#324); a 4xx answer about this very event id stays a plain message because repeating it changes
 * nothing. While a booking is outstanding its confirm button says `Booking...` instead of looking
 * like a dead button.
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import BaseButton from '../components/ui/BaseButton.vue'
import LoadError from '../components/ui/LoadError.vue'
import { ApiError, createBooking } from '../api/bookings'
import { fetchEvent, type Event } from '../api/events'
import { isRetryableError } from '../api/http'
import { formatPln } from '../utils/formatPrice'

const MIN_TICKETS = 1
const MAX_TICKETS = 10

/** Shown for 5xx, unparseable bodies and network failures (N3). */
const BOOKING_UNAVAILABLE = 'Booking is temporarily unavailable, please try again later'
const EVENT_UNAVAILABLE = 'Event details are temporarily unavailable, please try again later'

const route = useRoute()
const router = useRouter()
const eventId = Number(route.params.eventId)

const event = ref<Event | null>(null)
const loading = ref(true)
const loadError = ref<string | null>(null)
/** Whether the last failure was a 5xx or a network failure, the only ones worth a `Try again`. */
const loadRetryable = ref(true)

const tickets = ref(String(MIN_TICKETS))
const ticketsError = ref<string | null>(null)
const submitting = ref(false)
const submitError = ref<string | null>(null)

/** The typed count as an integer, or `null` while the field holds nothing usable (blank, half, junk). */
const typedCount = computed<number | null>(() => {
  // A number input hands v-model a number as soon as the value parses, so normalise before reading.
  const raw = String(tickets.value ?? '').trim()
  const value = Number(raw)
  return raw !== '' && Number.isInteger(value) ? value : null
})

/** The highest count the stepper may produce: the 1-10 cap or the remaining availability, whichever is smaller. */
const ticketLimit = computed(() =>
  event.value === null ? MAX_TICKETS : Math.max(0, Math.min(MAX_TICKETS, event.value.availableTickets)),
)

/** Why the count is capped below the 10-ticket maximum, or `null` while availability is not the limit (#319). */
const availabilityReason = computed<string | null>(() => {
  if (event.value === null || event.value.availableTickets >= MAX_TICKETS) {
    return null
  }
  const left = Math.max(0, event.value.availableTickets)
  return left === 0 ? 'This event is sold out' : `Only ${left} ticket${left === 1 ? '' : 's'} left`
})

const soldOut = computed(() => event.value !== null && event.value.availableTickets <= 0)

/** Where the stepper stands: an unusable field is treated as the smallest allowed count. */
const stepperCount = computed(() => typedCount.value ?? MIN_TICKETS)
const canDecrease = computed(() => stepperCount.value > MIN_TICKETS)
const canIncrease = computed(() => stepperCount.value < ticketLimit.value)

/** Price to expect before confirming; only for a count the endpoint would accept. */
const formTotal = computed<number | null>(() => {
  const count = typedCount.value
  if (event.value === null || count === null || count < MIN_TICKETS || count > ticketLimit.value) {
    return null
  }
  return event.value.price * count
})

function step(delta: number): void {
  const next = typedCount.value === null ? MIN_TICKETS : stepperCount.value + delta
  const clamped = Math.max(MIN_TICKETS, Math.min(ticketLimit.value, next))
  tickets.value = String(clamped)
  // When the clamp came from availability rather than the 1-10 range, name why (#319).
  ticketsError.value =
    next > ticketLimit.value && ticketLimit.value < MAX_TICKETS ? availabilityReason.value : null
}

onMounted(loadEvent)

/** Fetches the event being booked; also the retry target behind `Try again` (#324). */
async function loadEvent(): Promise<void> {
  loading.value = true
  loadError.value = null
  try {
    event.value = await fetchEvent(eventId)
  } catch (reason: unknown) {
    loadRetryable.value = isRetryableError(reason)
    loadError.value = messageOf(reason, EVENT_UNAVAILABLE)
  } finally {
    loading.value = false
  }
}

async function onSubmit(): Promise<void> {
  ticketsError.value = null
  submitError.value = null
  const count = Number(tickets.value)
  if (!Number.isInteger(count) || count < MIN_TICKETS || count > MAX_TICKETS) {
    ticketsError.value = `Choose between ${MIN_TICKETS} and ${MAX_TICKETS} tickets`
    return
  }
  if (count > ticketLimit.value) {
    ticketsError.value = availabilityReason.value ?? `Choose between ${MIN_TICKETS} and ${MAX_TICKETS} tickets`
    return
  }
  submitting.value = true
  try {
    const placed = await createBooking({ eventId, tickets: count })
    await router.replace({ name: 'booking-details', params: { id: placed.id } })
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
    <h2>Book without choosing seats</h2>
    <p class="mode-switch">
      Want your own seats instead?
      <RouterLink class="seat-map-link" :to="`/events/${eventId}/seats`">Choose seats</RouterLink>
    </p>

    <p v-if="loading" class="loading">Loading event...</p>
    <LoadError
      v-else-if="loadError !== null"
      :message="loadError"
      :retryable="loadRetryable"
      @retry="loadEvent"
    />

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

      <form class="booking-form" novalidate @submit.prevent="onSubmit">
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
            :max="ticketLimit"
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
        <p v-else-if="availabilityReason !== null" class="availability-reason">{{ availabilityReason }}</p>
        <p v-if="formTotal !== null" class="form-total tabular-figures">Total: {{ formatPln(formTotal) }}</p>
        <p v-if="submitError" class="error submit-error" role="alert">{{ submitError }}</p>
        <button
          type="submit"
          class="confirm"
          :disabled="submitting || soldOut"
          :aria-busy="submitting ? 'true' : undefined"
        >
          {{ submitting ? 'Booking...' : 'Book' }}
        </button>
      </form>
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

/* #319: why the stepper stops below 10 (or at sold out) reads next to the count, not as an error. */
.availability-reason {
  color: var(--color-text-muted);
  margin: 0;
}

.mode-switch {
  color: var(--color-text-muted);
}

.error {
  color: var(--color-danger);
}
</style>
