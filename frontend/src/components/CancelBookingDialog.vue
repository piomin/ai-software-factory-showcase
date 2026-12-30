<script setup lang="ts">
/**
 * Cancelling one reservation (issue #219, req 1.4) follows the same rule as cancelling an event:
 * the customer first sees what the button does - release the held seats, and for a paid booking also
 * get the money back - and only then presses confirm. The dialog owns the call, so `cancelBooking`
 * never runs while the customer is still reading; a dismiss closes it without any request.
 *
 * The confirm button posts once and is disabled while the answer is outstanding. A rejected attempt
 * keeps the dialog open with the service's own Problem Details text so a 409 ("already cancelled or
 * expired") can be retried or dismissed (N3).
 */
import { computed, ref } from 'vue'

import { ApiError, cancelBooking, type Booking } from '../api/bookings'
import { formatPln } from '../utils/formatPrice'

/** Shown for 5xx, unparseable bodies and network failures (N3). */
const CANCEL_UNAVAILABLE = 'Cancelling is temporarily unavailable, please try again later'
const CANCELLED_MESSAGE = 'The reservation is cancelled and the tickets are released.'

const props = defineProps<{ booking: Booking }>()

const emit = defineEmits<{
  (e: 'cancelled', booking: Booking): void
  (e: 'closed'): void
}>()

const pending = ref(false)
const error = ref<string | null>(null)
const cancelled = ref<Booking | null>(null)

const summary = computed(() =>
  props.booking.status === 'CONFIRMED'
    ? `You paid ${formatPln(props.booking.amount)}. Cancelling releases the tickets and refunds that amount.`
    : 'Cancelling releases the held tickets and nothing is charged.',
)

async function onConfirm(): Promise<void> {
  if (pending.value) {
    return
  }
  pending.value = true
  error.value = null
  try {
    const result = await cancelBooking(props.booking.id)
    cancelled.value = result
    emit('cancelled', result)
  } catch (reason: unknown) {
    error.value = messageOf(reason)
  } finally {
    pending.value = false
  }
}

function messageOf(reason: unknown): string {
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return CANCEL_UNAVAILABLE
}
</script>

<template>
  <div class="cancel-booking-backdrop">
    <section
      class="cancel-booking-dialog"
      role="dialog"
      aria-modal="true"
      aria-label="Cancel reservation"
    >
      <h2>Cancel reservation {{ booking.id }}</h2>

      <p v-if="cancelled === null" class="summary cancel-summary">{{ summary }}</p>

      <p v-if="error !== null" class="error dialog-error" role="alert">{{ error }}</p>
      <p v-if="cancelled !== null" class="success cancel-confirmed" role="status">
        {{ CANCELLED_MESSAGE }}
      </p>

      <div class="dialog-actions">
        <button v-if="cancelled === null" type="button" class="confirm" :disabled="pending" @click="onConfirm">
          Cancel reservation
        </button>
        <button type="button" class="dismiss" @click="emit('closed')">
          {{ cancelled === null ? 'Keep reservation' : 'Close' }}
        </button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.cancel-booking-backdrop {
  position: fixed;
  inset: 0;
  background: rgb(0 0 0 / 40%);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 1rem;
}

.cancel-booking-dialog {
  width: 100%;
  max-width: 32rem;
  padding: 1rem;
  background: #fff;
  border-radius: 4px;
}

.summary {
  font-weight: 600;
}

.error {
  color: #b00020;
}

.success {
  color: #1b7f3a;
}

.dialog-actions button + button {
  margin-left: 0.5rem;
}
</style>
