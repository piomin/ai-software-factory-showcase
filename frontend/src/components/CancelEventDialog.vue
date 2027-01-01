<script setup lang="ts">
/**
 * Cancelling an event (req 5.1/5.5, on the shared `BaseDialog` since 10.3 of #260): the organizer
 * has to give a reason and see what the action does before pressing confirm - how many
 * reservations are cancelled and how much money goes back - so the numbers come straight from the
 * event the API returned: `soldTickets` are the paid reservations and
 * `capacity - availableTickets - soldTickets` the ones still held by a cart.
 *
 * The shared dialog adds the focus trap, Escape as a safe exit and focus return; its close button
 * keeps the event just like the explicit "Keep event" button does.
 *
 * A reason is required locally, so an empty one never reaches the service. The confirm button calls
 * `cancelEvent` once; when the answer says the refunds are not settled yet (202 / `refundsPending`)
 * the event is cancelled already, so the dialog says the refunds are still in progress and keeps
 * the button as a retry (N3) instead of pretending the money moved.
 */
import { computed, ref } from 'vue'

import {
  ApiError,
  cancelEvent,
  MANAGEMENT_UNAVAILABLE_MESSAGE,
  type EventCancellation,
} from '../api/events'
import { formatPln } from '../utils/formatPrice'
import BaseDialog from './ui/BaseDialog.vue'
import FormField from './ui/FormField.vue'

/** The part of an event the summary needs; satisfied by both `ManagedEvent` and `OwnedEvent`. */
interface CancellableEvent {
  id: number
  name: string
  price: number
  capacity: number
  availableTickets: number
  soldTickets: number
}

const REFUNDS_PENDING_MESSAGE = 'refunds are still in progress, you can retry'
const REFUNDS_SETTLED_MESSAGE = 'The event is cancelled and every refund is settled.'

const props = defineProps<{ event: CancellableEvent }>()

const emit = defineEmits<{
  (e: 'cancelled', cancellation: EventCancellation): void
  (e: 'closed'): void
}>()

const reason = ref('')
const submitted = ref(false)
const pending = ref(false)
const error = ref<string | null>(null)
const cancellation = ref<EventCancellation | null>(null)

const heldTickets = computed(() =>
  Math.max(0, props.event.capacity - props.event.availableTickets - props.event.soldTickets),
)
const reservationCount = computed(() => props.event.soldTickets + heldTickets.value)
const refundTotal = computed(() => props.event.soldTickets * props.event.price)
const summary = computed(
  () =>
    `${reservationCount.value} ${reservationCount.value === 1 ? 'reservation' : 'reservations'} ` +
    `will be cancelled, total refund ${formatPln(refundTotal.value)}`,
)
const reasonError = computed(() => (reason.value.trim() === '' ? 'reason is required' : null))
const shownReasonError = computed(() => (submitted.value ? reasonError.value : null))
const refundsPending = computed(() => cancellation.value?.refundsPending === true)

async function onConfirm(): Promise<void> {
  if (pending.value) {
    return
  }
  submitted.value = true
  error.value = null
  if (reasonError.value !== null) {
    return
  }
  pending.value = true
  try {
    const result = await cancelEvent(props.event.id, reason.value.trim())
    cancellation.value = result
    emit('cancelled', result)
  } catch (reasonOfFailure: unknown) {
    error.value = messageOf(reasonOfFailure)
  } finally {
    pending.value = false
  }
}

function messageOf(reasonOfFailure: unknown): string {
  if (reasonOfFailure instanceof ApiError && reasonOfFailure.status >= 400 && reasonOfFailure.status < 500) {
    return reasonOfFailure.detail
  }
  return MANAGEMENT_UNAVAILABLE_MESSAGE
}
</script>

<template>
  <BaseDialog
    :open="true"
    :title="`Cancel ${event.name}`"
    close-label="Close without cancelling"
    @close="emit('closed')"
  >
    <div class="cancel-dialog">
      <p class="summary reservation-summary">{{ summary }}</p>

      <p v-if="error !== null" class="error dialog-error" role="alert">{{ error }}</p>
      <p v-if="refundsPending" class="warning refunds-pending" role="status">{{ REFUNDS_PENDING_MESSAGE }}</p>
      <p v-else-if="cancellation !== null" class="success refunds-settled" role="status">
        {{ REFUNDS_SETTLED_MESSAGE }}
      </p>

      <template v-if="cancellation === null || refundsPending">
        <FormField id="cancel-reason" label="Reason" :error="shownReasonError" required>
          <textarea
            id="cancel-reason"
            v-model="reason"
            name="reason"
            rows="3"
            :aria-invalid="shownReasonError !== null ? 'true' : undefined"
            :aria-describedby="shownReasonError !== null ? 'cancel-reason-error' : undefined"
          />
        </FormField>
        <div class="dialog-actions">
          <button
            type="button"
            class="confirm"
            :disabled="pending"
            :aria-busy="pending ? 'true' : undefined"
            @click="onConfirm"
          >
            {{ pending ? 'Cancelling...' : refundsPending ? 'Retry cancellation' : 'Cancel event' }}
          </button>
          <button type="button" class="dismiss" @click="emit('closed')">Keep event</button>
        </div>
      </template>
      <button v-else type="button" class="dismiss close" @click="emit('closed')">Close</button>
    </div>
  </BaseDialog>
</template>

<style scoped>
/* The dialog's own text colours are the design tokens now (#313): the pre-redesign light-theme
   values made the warning and the success line unreadable on the dark shell. */
.cancel-dialog {
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
}

.summary {
  font-weight: 600;
}

.cancel-dialog textarea {
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-xs);
  font-size: 1rem;
  padding: var(--space-xs);
}

.error {
  color: var(--color-danger);
}

.warning {
  color: var(--color-accent);
}

.success {
  color: var(--color-success);
}

.dialog-actions button + button {
  margin-left: var(--space-xs);
}
</style>
