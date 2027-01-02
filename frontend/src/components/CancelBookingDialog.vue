<script setup lang="ts">
/**
 * Cancelling one reservation (issue #219, req 1.4, on the shared `BaseDialog` since 10.3 of #260)
 * follows the same rule as cancelling an event: the customer first sees what the button does -
 * release the held seats, and for a paid booking also get the money back - and only then presses
 * confirm. The dialog owns the call, so `cancelBooking` never runs while the customer is still
 * reading; a dismiss - the "Keep reservation" button, the dialog close button or Escape - closes
 * it without any request, and the shared dialog adds the focus trap and focus return.
 *
 * The confirm button posts once and, while the answer is outstanding, is disabled *and* says what
 * it is waiting for - `Cancelling...` - so a slow service never looks like a dead button (#324).
 * A rejected attempt
 * keeps the dialog open with the service's own Problem Details text so a 409 ("already cancelled or
 * expired") can be retried or dismissed (N3).
 */
import { computed, ref } from 'vue'

import { ApiError, cancelBooking, type Booking } from '../api/bookings'
import { formatPln } from '../utils/formatPrice'
import BaseDialog from './ui/BaseDialog.vue'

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
  <BaseDialog
    :open="true"
    :title="`Cancel reservation ${booking.id}`"
    close-label="Close without cancelling"
    @close="emit('closed')"
  >
    <div class="cancel-booking-dialog">
      <p v-if="cancelled === null" class="summary cancel-summary">{{ summary }}</p>

      <p v-if="error !== null" class="error dialog-error" role="alert">{{ error }}</p>
      <p v-if="cancelled !== null" class="success cancel-confirmed" role="status">
        {{ CANCELLED_MESSAGE }}
      </p>

      <div class="dialog-actions">
        <button
          v-if="cancelled === null"
          type="button"
          class="confirm"
          :disabled="pending"
          :aria-busy="pending ? 'true' : undefined"
          @click="onConfirm"
        >
          {{ pending ? 'Cancelling...' : 'Cancel reservation' }}
        </button>
        <button type="button" class="dismiss" @click="emit('closed')">
          {{ cancelled === null ? 'Keep reservation' : 'Close' }}
        </button>
      </div>
    </div>
  </BaseDialog>
</template>

<style scoped>
/* Token colours only (#313) - the old light-theme red and green were unreadable on the dark shell. */
.cancel-booking-dialog {
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
}

.summary {
  font-weight: 600;
}

.error {
  color: var(--color-danger);
}

.success {
  color: var(--color-success);
}

.dialog-actions button + button {
  margin-left: var(--space-xs);
}
</style>
