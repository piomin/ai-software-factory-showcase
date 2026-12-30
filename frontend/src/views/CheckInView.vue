<script setup lang="ts">
/**
 * Door check-in screen of one owned event (#256, req 6.1-6.4). The code field is the only control:
 * it takes focus as soon as the screen opens and a submit fires on Enter, so a handheld
 * keyboard-wedge scanner (which types the code and ends with Enter), a typed code and a pasted code
 * all take the very same path. After every attempt - admitted or refused - the field is emptied and
 * refocused, so the next guest is scanned without touching the screen.
 *
 * The answer is written into an always-present `aria-live="assertive"` region (6.3): it is never
 * added or removed, only its text changes, which is what makes screen readers read it out, and the
 * door answer is meant to interrupt. The plain-text lines name the guest for an admitted ticket, the
 * first check-in time for one already used (the server detail is the only place that time appears -
 * see the #253 note on `ApiError`), and say voided, not found or check-in refused for the rest.
 *
 * Below the answer the organizer roster and the issued/checked-in/remaining counters are re-read
 * only after a *successful* check-in (6.4), so the numbers move exactly when somebody was let in.
 * While one check-in is in flight further Enters are ignored, never queued: the screen serves one
 * guest at a time. The scanned code is never echoed back, kept in state or put in a URL (N5).
 */
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import {
  ApiError,
  checkInTicket,
  fetchEventTickets,
  UNAVAILABLE_MESSAGE,
  type OrganizerTicketList,
  type TicketCheckIn,
} from '../api/tickets'

const NOT_FOUND_MESSAGE = 'Ticket not found - no admission'
const VOIDED_MESSAGE = 'Ticket voided - no admission'
const NOT_PUBLISHED_MESSAGE = 'Check-in is only possible for a published event'
const NO_ACCESS_MESSAGE = 'You do not have access to the check-in screen of this event.'
const INVALID_EVENT_MESSAGE = 'This check-in address does not name an event.'
const LIST_UNAVAILABLE_MESSAGE = 'The ticket list is temporarily unavailable'
const NO_SEAT_LABEL = 'no seat'

const route = useRoute()
const eventId = Number(route.params.eventId)
const invalidEvent = !Number.isInteger(eventId) || eventId <= 0

const codeInput = ref<HTMLInputElement | null>(null)
const typedCode = ref('')
const checkingIn = ref(false)
const resultMessage = ref('')
const resultKind = ref('')

const list = ref<OrganizerTicketList | null>(null)
const listLoading = ref(true)
const listError = ref<string | null>(null)
const forbidden = ref(false)

const rows = computed(() => list.value?.tickets ?? [])

onMounted(async () => {
  if (invalidEvent) {
    listLoading.value = false
    listError.value = INVALID_EVENT_MESSAGE
    return
  }
  codeInput.value?.focus()
  await loadRoster()
})

/**
 * Checks the code that is in the field. The field is cleared before the call goes out so a scanner
 * burst can never accumulate into the next code, and cleared again afterwards so every attempt ends
 * on an empty, focused input - the state the next scan needs.
 */
async function checkIn(): Promise<void> {
  if (invalidEvent || checkingIn.value) {
    return
  }
  const code = typedCode.value.trim()
  typedCode.value = ''
  if (code === '') {
    return
  }
  checkingIn.value = true
  try {
    const admitted = await checkInTicket(eventId, code)
    resultKind.value = 'admitted'
    resultMessage.value = admittedText(admitted)
    await loadRoster()
  } catch (reason: unknown) {
    forbidden.value = isForbidden(reason)
    resultKind.value = 'refused'
    resultMessage.value = forbidden.value ? NO_ACCESS_MESSAGE : refusalMessageOf(reason)
  } finally {
    checkingIn.value = false
    typedCode.value = ''
    await nextTick()
    codeInput.value?.focus()
  }
}

/** Re-reads the roster and the counters; only a successful check-in may have changed them. */
async function loadRoster(): Promise<void> {
  listLoading.value = true
  listError.value = null
  try {
    list.value = await fetchEventTickets(eventId)
  } catch (reason: unknown) {
    forbidden.value = isForbidden(reason)
    listError.value = isForbidden(reason) ? null : listMessageOf(reason)
  } finally {
    listLoading.value = false
  }
}

function admittedText(admitted: TicketCheckIn): string {
  const seat = admitted.seat ?? NO_SEAT_LABEL
  return `Admitted: ${admitted.guestName} - ${seat}`
}

/**
 * Maps the typed rejections of the ticket client (6.3) onto one plain-text line. The already-used
 * and the window answers keep the server wording because that is where the first check-in time and
 * the "not open yet" / "has closed" difference live; `ApiError` exposes neither as a field.
 */
function refusalMessageOf(reason: unknown): string {
  if (!(reason instanceof ApiError) || isUnavailable(reason)) {
    return UNAVAILABLE_MESSAGE
  }
  switch (reason.title) {
    case 'Ticket Voided':
      return VOIDED_MESSAGE
    case 'Ticket Not Found':
    case 'Event Not Found':
      return NOT_FOUND_MESSAGE
    case 'Event Not Published':
      return NOT_PUBLISHED_MESSAGE
    default:
      // 'Ticket Already Checked In' and 'Check-in Window' are told in the words of the service:
      // they carry the first check-in time and the "not open yet" / "has closed" difference.
      return asSentence(reason.detail)
  }
}

/** 5xx, 503 from event-service and a request that never got an answer changed no ticket (N3/N6). */
function isUnavailable(error: ApiError): boolean {
  return error.status === 0 || error.status >= 500
}

function listMessageOf(reason: unknown): string {
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return asSentence(reason.detail)
  }
  return LIST_UNAVAILABLE_MESSAGE
}

function isForbidden(reason: unknown): boolean {
  return reason instanceof ApiError && reason.status === 403
}

/** Problem details arrive as lowercase fragments; the result line reads as a sentence. */
function asSentence(value: string): string {
  if (value === '') {
    return UNAVAILABLE_MESSAGE
  }
  return value.charAt(0).toUpperCase() + value.slice(1)
}
</script>

<template>
  <section class="check-in-view">
    <h2>Ticket check-in</h2>

    <div v-if="forbidden" class="no-access" role="alert">
      <p class="no-access-message">{{ NO_ACCESS_MESSAGE }}</p>
    </div>

    <template v-else>
      <form class="check-in-form" @submit.prevent="checkIn">
        <label for="ticket-code">Scan or enter a ticket code</label>
        <input
          id="ticket-code"
          ref="codeInput"
          v-model="typedCode"
          class="code-input"
          name="code"
          type="text"
          autocomplete="off"
          autocorrect="off"
          autocapitalize="none"
          :spellcheck="false"
          @keydown.enter.prevent="checkIn"
        />
        <button type="submit" class="submit" :disabled="checkingIn">Check in</button>
      </form>

      <p
        class="check-in-result"
        :class="resultKind"
        role="status"
        aria-live="assertive"
        aria-atomic="true"
      >{{ resultMessage }}</p>

      <p v-if="listLoading" class="loading">Loading tickets...</p>
      <p v-else-if="listError !== null" class="error list-error" role="alert">{{ listError }}</p>

      <template v-else-if="list !== null">
        <dl class="counters">
          <dt>Issued</dt>
          <dd class="counter counter-issued">{{ list.issued }}</dd>
          <dt>Checked in</dt>
          <dd class="counter counter-checked-in">{{ list.checkedIn }}</dd>
          <dt>Remaining</dt>
          <dd class="counter counter-remaining">{{ list.remaining }}</dd>
        </dl>

        <p v-if="rows.length === 0" class="empty">No tickets have been issued for this event yet.</p>

        <table v-else class="ticket-table">
          <thead>
            <tr>
              <th>Guest</th>
              <th>Seat</th>
              <th>Status</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row, index) in rows" :key="index" class="ticket-row">
              <td class="guest">{{ row.guestName }}</td>
              <td class="seat">{{ row.seat ?? '-' }}</td>
              <td class="status">{{ row.status }}</td>
            </tr>
          </tbody>
        </table>
      </template>

      <RouterLink class="back-link" to="/my-events">Back to my events</RouterLink>
    </template>
  </section>
</template>

<style scoped>
.check-in-view {
  max-width: 720px;
  margin: 0 auto;
}

.check-in-form {
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
  margin-bottom: 0.75rem;
}

.code-input {
  padding: 0.5rem;
  font-size: 1.1rem;
  font-family: monospace;
}

.submit {
  align-self: flex-start;
  cursor: pointer;
}

.check-in-result {
  min-height: 1.5rem;
  margin: 0 0 1rem;
  font-weight: 600;
}

.check-in-result.admitted {
  color: #1b7f3a;
}

.check-in-result.refused {
  color: #b00020;
}

.counters {
  display: flex;
  gap: 1.5rem;
  margin: 0 0 1rem;
}

.counters dt {
  font-size: 0.85rem;
  text-transform: uppercase;
}

.counters dd {
  margin: 0;
  font-size: 1.3rem;
  font-weight: 600;
}

.ticket-table {
  width: 100%;
  border-collapse: collapse;
  margin-bottom: 1rem;
}

.ticket-table th,
.ticket-table td {
  text-align: left;
  padding: 0.5rem;
  border-bottom: 1px solid #ddd;
}

.no-access {
  padding: 1rem;
  border: 1px solid #ddd;
  border-radius: 4px;
}

.no-access-message,
.error {
  color: #b00020;
}

.empty {
  font-style: italic;
}
</style>
