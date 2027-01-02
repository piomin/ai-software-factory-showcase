<script setup lang="ts">
/**
 * Door check-in screen of one owned event (#256, req 6.1-6.4), laid out for at-the-door use
 * (#307, req 11 of #260): a large code field, large counters and an arrivals progress bar, so the
 * numbers read from a metre away, while the answer dominates the screen in >= 32 px text next to
 * an outcome-specific icon. Every outcome - admitted, already used, void, not found, check-in
 * closed - is told by its own icon and its own words, never by colour alone (N3), so it is
 * distinguishable from two metres and by shape alone.
 *
 * The code field is the only control: it takes focus as soon as the screen opens and a submit
 * fires on Enter, so a handheld keyboard-wedge scanner (which types the code and ends with
 * Enter), a typed code and a pasted code all take the very same path. After every attempt -
 * admitted or refused - the field is emptied and refocused, so the next guest is scanned without
 * touching the screen (#214 behaviour, unchanged).
 *
 * The answer is written into an always-present `aria-live="assertive"` region (6.3): it is never
 * added or removed, only its text changes, which is what makes screen readers read it out, and the
 * door answer is meant to interrupt. The icon beside it is `aria-hidden` - the announced text
 * already names the outcome, so the region's text stays exactly the plain-text line. The lines
 * name the guest for an admitted ticket, the first check-in time for one already used (the server
 * detail is the only place that time appears - see the #253 note on `ApiError`), and say voided,
 * not found or check-in refused for the rest.
 *
 * Below the answer the organizer roster, the issued/checked-in/remaining counters and the
 * arrivals progress bar are re-read only after a *successful* check-in (6.4), so the numbers move
 * exactly when somebody was let in. While one check-in is in flight further Enters are ignored,
 * never queued: the screen serves one guest at a time. The scanned code is never echoed back,
 * kept in state or put in a URL (N5).
 */
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import BaseIcon from '../components/ui/BaseIcon.vue'
import type { UiIconName } from '../components/ui/icons'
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

/**
 * The outcome of the last attempt. Each one carries its own icon and its own words - colour is
 * only an extra cue, never the difference (N3).
 */
type CheckInOutcome =
  | 'admitted'
  | 'already-used'
  | 'void'
  | 'not-found'
  | 'closed'
  | 'no-access'
  | 'unavailable'
  | 'refused'

const OUTCOME_ICONS: Record<CheckInOutcome, UiIconName> = {
  admitted: 'check',
  'already-used': 'info',
  void: 'danger',
  'not-found': 'search',
  closed: 'warning',
  'no-access': 'close',
  unavailable: 'close',
  refused: 'close',
}

const route = useRoute()
const eventId = Number(route.params.eventId)
const invalidEvent = !Number.isInteger(eventId) || eventId <= 0

const codeInput = ref<HTMLInputElement | null>(null)
const typedCode = ref('')
const checkingIn = ref(false)
const resultMessage = ref('')
const resultOutcome = ref<CheckInOutcome | ''>('')

const list = ref<OrganizerTicketList | null>(null)
const listLoading = ref(true)
const listError = ref<string | null>(null)
const forbidden = ref(false)

const rows = computed(() => list.value?.tickets ?? [])
const resultIconName = computed<UiIconName | null>(() =>
  resultOutcome.value === '' ? null : OUTCOME_ICONS[resultOutcome.value],
)
const outcomeClass = computed(() =>
  resultOutcome.value === '' ? null : `outcome-${resultOutcome.value}`,
)
const arrivalsPercent = computed(() => {
  if (list.value === null || list.value.issued === 0) {
    return 0
  }
  return Math.round((list.value.checkedIn / list.value.issued) * 100)
})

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
    resultOutcome.value = 'admitted'
    resultMessage.value = admittedText(admitted)
    await loadRoster()
  } catch (reason: unknown) {
    forbidden.value = isForbidden(reason)
    if (forbidden.value) {
      resultOutcome.value = 'no-access'
      resultMessage.value = NO_ACCESS_MESSAGE
    } else {
      const refusal = refusalOf(reason)
      resultOutcome.value = refusal.outcome
      resultMessage.value = refusal.message
    }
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
 * Maps the typed rejections of the ticket client (6.3) onto one plain-text line and the outcome
 * that names its icon. The already-used and the window answers keep the server wording because
 * that is where the first check-in time and the "not open yet" / "has closed" difference live;
 * `ApiError` exposes neither as a field.
 */
function refusalOf(reason: unknown): { outcome: CheckInOutcome; message: string } {
  if (!(reason instanceof ApiError) || isUnavailable(reason)) {
    return { outcome: 'unavailable', message: UNAVAILABLE_MESSAGE }
  }
  switch (reason.title) {
    case 'Ticket Voided':
      return { outcome: 'void', message: VOIDED_MESSAGE }
    case 'Ticket Not Found':
    case 'Event Not Found':
      return { outcome: 'not-found', message: NOT_FOUND_MESSAGE }
    case 'Event Not Published':
      return { outcome: 'closed', message: NOT_PUBLISHED_MESSAGE }
    case 'Ticket Already Checked In':
      return { outcome: 'already-used', message: asSentence(reason.detail) }
    case 'Check-in Window':
      return { outcome: 'closed', message: asSentence(reason.detail) }
    default:
      return { outcome: 'refused', message: asSentence(reason.detail) }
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

      <div class="check-in-answer" :class="outcomeClass">
        <!--
          `:key` on the answer text re-mounts this aria-hidden icon whenever the answer changes, which
          is what replays its entrance (#313): at the door the same outcome can follow each other and
          a class alone would not restart the animation. The live region below is deliberately NOT
          keyed - it must never be added or removed, only its text changes - and the icon carries no
          text, so what a screen reader reads out is still exactly the plain line it was.
        -->
        <span
          v-if="resultIconName !== null"
          :key="resultMessage"
          class="result-icon"
          :data-icon="resultIconName"
          aria-hidden="true"
        >
          <BaseIcon :name="resultIconName" :size="72" class="result-icon-svg" />
        </span>
        <p
          class="check-in-result"
          :class="outcomeClass"
          role="status"
          aria-live="assertive"
          aria-atomic="true"
        >{{ resultMessage }}</p>
      </div>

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

        <div class="arrivals">
          <div
            class="arrivals-bar"
            role="progressbar"
            aria-label="Arrivals progress"
            :aria-valuenow="arrivalsPercent"
            aria-valuemin="0"
            aria-valuemax="100"
          >
            <div class="arrivals-fill" :style="{ width: `${arrivalsPercent}%` }"></div>
          </div>
          <p class="arrivals-caption">{{ list.checkedIn }} of {{ list.issued }} checked in</p>
        </div>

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
/* At-the-door layout (#307): everything readable from a metre, usable down to a 360 px portrait
   screen. The #279 shell constrains the page width through the route layout, so the view itself
   sets no page max-width and simply stacks its blocks. */

.check-in-view {
  display: flex;
  flex-direction: column;
  gap: var(--space-m);
}

.check-in-view h2 {
  margin: 0;
}

.check-in-form {
  display: flex;
  flex-direction: column;
  gap: var(--space-2xs);
}

.check-in-form label {
  font-family: var(--font-heading);
  font-size: 1.25rem;
}

.code-input {
  background-color: var(--color-surface);
  border: 2px solid var(--color-border-control);
  border-radius: var(--radius-s);
  color: var(--color-text);
  font-family: monospace;
  /* Large enough to read at the door and to keep the mobile browser from zooming on focus. */
  font-size: max(1.5rem, 4vw);
  padding: var(--space-s) var(--space-m);
  width: 100%;
}

.code-input:focus-visible {
  outline: 3px solid var(--color-accent);
  outline-offset: 2px;
}

.submit {
  align-self: flex-start;
  background-color: var(--color-accent);
  border: 2px solid var(--color-accent);
  border-radius: var(--radius-s);
  color: var(--color-background);
  cursor: pointer;
  font-family: var(--font-heading);
  font-size: 1.25rem;
  font-weight: 700;
  margin-top: var(--space-2xs);
  padding: var(--space-xs) var(--space-xl);
}

.submit:disabled {
  cursor: default;
  opacity: 0.6;
}

/* The answer dominates a large area; icon and words - not colour - carry the outcome (N3). */
.check-in-answer {
  align-items: center;
  border: 4px solid var(--color-border-control);
  border-radius: var(--radius-m);
  display: flex;
  gap: var(--space-l);
  min-height: 9rem;
  padding: var(--space-l);
}

.check-in-answer.outcome-admitted {
  border-color: var(--color-success);
}

.check-in-answer.outcome-already-used,
.check-in-answer.outcome-void,
.check-in-answer.outcome-not-found,
.check-in-answer.outcome-closed,
.check-in-answer.outcome-no-access,
.check-in-answer.outcome-unavailable,
.check-in-answer.outcome-refused {
  border-color: var(--color-danger);
}

.result-icon {
  color: var(--color-text);
  display: flex;
  flex: none;
}

.check-in-answer.outcome-admitted .result-icon {
  color: var(--color-success);
}

.check-in-answer.outcome-already-used .result-icon,
.check-in-answer.outcome-void .result-icon,
.check-in-answer.outcome-not-found .result-icon,
.check-in-answer.outcome-closed .result-icon,
.check-in-answer.outcome-no-access .result-icon,
.check-in-answer.outcome-unavailable .result-icon,
.check-in-answer.outcome-refused .result-icon {
  color: var(--color-danger);
}

/*
 * Motion explains the answer (issue #313, 12.1 of #260): an admitted guest settles into place, every
 * refusal is nudged sideways, so the two answers differ in movement as well as in icon and words -
 * readable across a queue without a colour check and without a single extra word in the announced
 * line. `--motion-interaction` (300 ms) is the cap, not a wait: the code field is already empty and
 * focused before the cue runs and the cue is aria-hidden, so the next scan never queues behind it
 * (12.2).
 */
.check-in-answer.outcome-admitted .result-icon {
  animation: outcome-admitted var(--motion-interaction) var(--easing-entrance);
}

.check-in-answer.outcome-already-used .result-icon,
.check-in-answer.outcome-void .result-icon,
.check-in-answer.outcome-not-found .result-icon,
.check-in-answer.outcome-closed .result-icon,
.check-in-answer.outcome-no-access .result-icon,
.check-in-answer.outcome-unavailable .result-icon,
.check-in-answer.outcome-refused .result-icon {
  animation: outcome-refused var(--motion-interaction) var(--easing-standard);
}

@keyframes outcome-admitted {
  from {
    opacity: 0;
    transform: scale(0.6);
  }

  60% {
    transform: scale(1.08);
  }
}

@keyframes outcome-refused {
  0% {
    opacity: 0;
    transform: translateX(var(--space-2xs));
  }

  30% {
    opacity: 1;
    transform: translateX(calc(var(--space-2xs) * -1));
  }

  60% {
    transform: translateX(var(--space-2xs));
  }

  100% {
    transform: translateX(0);
  }
}

/* Reduced motion (12.3): the answer is simply there, at full size and centred, the moment the
   attempt is over. */
@media (prefers-reduced-motion: reduce) {
  .check-in-answer .result-icon {
    animation: none;
  }
}

.check-in-result {
  font-family: var(--font-heading);
  /* >= 32 px at every width, including a 360 px portrait screen. */
  font-size: max(2rem, 4vw);
  font-weight: 700;
  line-height: 1.2;
  margin: 0;
  overflow-wrap: break-word;
}

.counters {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2xs) var(--space-xl);
  margin: 0;
}

.counters dt {
  font-size: 1rem;
  text-transform: uppercase;
}

.counters dd {
  color: var(--color-accent);
  font-family: var(--font-heading);
  font-variant-numeric: tabular-nums;
  font-size: 2.5rem;
  font-weight: 700;
  line-height: 1.1;
  margin: 0 var(--space-l) 0 0;
}

.arrivals {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-s) var(--space-m);
}

.arrivals-bar {
  background-color: var(--color-surface-raised);
  border: 2px solid var(--color-border-control);
  border-radius: var(--radius-full);
  flex: 1 1 10rem;
  height: var(--space-l);
  overflow: hidden;
}

.arrivals-fill {
  background-color: var(--color-success);
  border-radius: var(--radius-full);
  height: 100%;
}

.arrivals-caption {
  color: var(--color-text-muted);
  margin: 0;
}

.ticket-table {
  width: 100%;
  border-collapse: collapse;
}

.ticket-table th,
.ticket-table td {
  text-align: left;
  padding: var(--space-xs);
  border-bottom: 1px solid var(--color-border-control);
}

.no-access {
  border: 2px solid var(--color-danger);
  border-radius: var(--radius-m);
  padding: var(--space-m);
}

.no-access-message,
.error {
  color: var(--color-danger);
  margin: 0;
}

.empty {
  color: var(--color-text-muted);
  font-style: italic;
  margin: 0;
}

.loading {
  color: var(--color-text-muted);
  margin: 0;
}

.back-link {
  align-self: flex-start;
  color: var(--color-accent);
}

@media (max-width: 420px) {
  .check-in-answer {
    align-items: flex-start;
    flex-direction: column;
    gap: var(--space-s);
    padding: var(--space-m);
  }

  .counters dd {
    margin-right: 0;
  }
}
</style>
