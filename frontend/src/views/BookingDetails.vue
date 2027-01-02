<script setup lang="ts">
/**
 * Details of a single reservation (req 4.3). Booked seats (sector, row and number) are shown for
 * seat-based bookings (req 4.5/6.5); bookings created before seat selection keep the legacy
 * ticket-count line. The booking-service answers an id owned by another customer, a legacy
 * owner-less id and an unknown id with the very same 404, and 401 when the
 * identity behind the token is gone - so both are rendered as "not found" here and never reveal
 * that the id exists (req 3.4).
 *
 * A reservation that still has to be paid is actionable (req 1.2-1.4): the card form posts to the
 * payment endpoint and keeps itself after a DECLINED answer so another card can be tried, the
 * remaining payment window ticks down from the UTC expiry (Assumption 7 - see `utils/utcTime`), and
 * cancelling always goes through an explicit confirmation dialog first.
 *
 * The screen is drawn as a paper ticket (req 7.2 of #260): a `TicketStub` with an `EventPoster`
 * thumbnail, dates and status only through the shared #263 formatters, and a countdown that is
 * emphasised once under two minutes are left.
 *
 * The payment page answers in one of three voices (req 6.2/6.4/6.5 of #261, issue #318). While a
 * window is open the first thing in the content is the call to action - "Reserved for you. Pay
 * within mm:ss to keep your seats." - with the amount and the card form right under it, so nothing
 * has to be hunted for; the ticking number itself is never a live region and only the two-minute
 * and expired transitions are announced (N3). Once the window has run out - on the client or as the
 * server's own `EXPIRED` answer - the card form is gone and the way back is the seat map of the
 * same event. An accepted payment moves the confirmation and the tickets link to the top of the
 * content and scrolls that block into view.
 *
 * The card form is laid out as one (req 7.3 of #260, issue #297): the card number groups into
 * 4-4-4-4 blocks while typing but only as a display format - `card.cardNumber` keeps the plain
 * digits, so the request body is byte-identical to what it was before; expiry and CVV share a
 * row. A DECLINED answer keeps every field filled and puts the reason into an inline `Alert`
 * right above the fields (req 7.4). An accepted payment is the moment: the ticket settles and a
 * PAID stamp presses in over `--motion-payment-success` (1.5s max, instant under
 * `prefers-reduced-motion`), and the way to the tickets page is one obvious link away (req 7.5).
 */
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import {
  ApiError,
  fetchBooking,
  payBooking,
  UNAVAILABLE_MESSAGE,
  type Booking,
  type CardDetails,
  type SeatOnBooking,
} from '../api/bookings'
import { fetchEvent } from '../api/events'
import { isRetryableError } from '../api/http'
import CancelBookingDialog from '../components/CancelBookingDialog.vue'
import Alert from '../components/ui/Alert.vue'
import BaseButton from '../components/ui/BaseButton.vue'
import BaseIcon from '../components/ui/BaseIcon.vue'
import EventPoster from '../components/ui/EventPoster.vue'
import FormField from '../components/ui/FormField.vue'
import LoadError from '../components/ui/LoadError.vue'
import StatusBadge from '../components/ui/StatusBadge.vue'
import TextInput from '../components/ui/TextInput.vue'
import TicketStub from '../components/ui/TicketStub.vue'
import { cardDigits, groupCardNumber } from '../utils/cardNumber'
import { formatEventDate, formatPln, formatTimeOfDay, MISSING_TEXT } from '../utils/format'
import { formatCountdown, parseUtcDateTime, remainingMs } from '../utils/utcTime'

const NOT_FOUND_MESSAGE = 'We couldn\'t find that reservation'
/** Shown for 5xx, unparseable bodies and network failures (N3). */
const DETAILS_UNAVAILABLE = 'Reservation details are temporarily unavailable, please try again later'
const DECLINED_MESSAGE = 'The card was declined, please try another card'
/** Stays on the screen where the cancel button was, once the dialog reported the cancel (#324). */
const CANCELLED_MESSAGE = 'Reservation cancelled'
const EXPIRED_MESSAGE = 'Payment window expired'
/** The only payment-window changes worth interrupting a screen reader for (N3). */
const URGENT_ANNOUNCEMENT = 'Under two minutes left to pay'
const COUNTDOWN_TICK_MS = 1000
/** Below this much time left the countdown switches to its emphasised style (req 7.2). */
const URGENT_WINDOW_MS = 2 * 60 * 1000

const route = useRoute()
const bookingId = Number(route.params.id)

const booking = ref<Booking | null>(null)
const eventName = ref('')
const loading = ref(true)
const errorMessage = ref<string | null>(null)
/** Whether the last load failure was a 5xx or a network failure: the only ones worth a `Try again`,
 * while the 401/404 of req 3.4 and any other 4xx are shown without that button (#324). */
const loadRetryable = ref(true)
/** The answer of a cancel that went through, shown where the cancel button was (#324). */
const cancelResult = ref<string | null>(null)

const card = ref<CardDetails>({ cardNumber: '', holderName: '', expiry: '', cvv: '' })
const paying = ref(false)
const paymentSubmitted = ref(false)
const paymentError = ref<string | null>(null)
const acceptedCard = ref<string | null>(null)
/** True from the instant this screen saw an accepted payment - drives the ticket-stamp moment. */
const paymentCelebrated = ref(false)
/** The success block at the top of the content; scrolled into view and focused once paid. */
const successBlock = ref<HTMLElement | null>(null)
const cancelling = ref(false)
const nowEpochMs = ref(Date.now())

let ticker: ReturnType<typeof setInterval> | null = null

const seats = computed<SeatOnBooking[]>(() => booking.value?.seats ?? [])
const hasSeats = computed(() => seats.value.length > 0)
const payable = computed(() => booking.value?.status === 'PENDING_PAYMENT')
const cancellable = computed(
  () => booking.value?.status === 'PENDING_PAYMENT' || booking.value?.status === 'CONFIRMED',
)

/** Instant the payment window closes, `null` when the reservation is not payable or unreadable. */
const expiryEpochMs = computed<number | null>(() =>
  payable.value ? parseUtcDateTime(booking.value?.expiresAt) : null,
)

/**
 * Countdown of the payment window as `mm:ss`, `null` when there is nothing to count down - either
 * nothing payable or an expiry the UTC reader refuses. Reaching zero is not part of this value:
 * that is when {@link expired} takes the screen over.
 */
const countdownText = computed<string | null>(() => {
  const expiry = expiryEpochMs.value
  if (expiry === null) {
    return null
  }
  const left = remainingMs(expiry, nowEpochMs.value)
  return left <= 0 ? null : formatCountdown(left)
})

/**
 * The payment window is over: either the service already answered `EXPIRED`, or the client watched
 * its own countdown reach zero. Both hide the card form - a payment that late would only be a 409.
 */
const expired = computed(() => {
  if (booking.value?.status === 'EXPIRED') {
    return true
  }
  const expiry = expiryEpochMs.value
  return expiry !== null && remainingMs(expiry, nowEpochMs.value) <= 0
})

/** True while a live payment window is down to its last two minutes (req 7.2). */
const countdownUrgent = computed(() => {
  const expiry = expiryEpochMs.value
  if (expiry === null) {
    return false
  }
  const left = remainingMs(expiry, nowEpochMs.value)
  return left > 0 && left <= URGENT_WINDOW_MS
})

/**
 * What the polite live region says (N3): deliberately not the ticking countdown, which would
 * interrupt a screen reader every second, but only the two steps a customer can still act on.
 * Cleared the moment the payment is accepted, so a stale warning never stays on screen.
 */
const paymentAnnouncement = computed(() => {
  if (paymentCelebrated.value || !payable.value) {
    return ''
  }
  if (expired.value) {
    return EXPIRED_MESSAGE
  }
  return countdownUrgent.value ? URGENT_ANNOUNCEMENT : ''
})

/**
 * Expiry as words instead of an ISO stamp; a value the UTC reader refuses is shown raw, exactly
 * like the countdown falls back to the raw text, so an odd server answer never renders "-".
 */
function formatExpiry(value: string | null): string {
  if (value === null) {
    return MISSING_TEXT
  }
  const trimmed = value.trim()
  if (parseUtcDateTime(trimmed) === null) {
    return trimmed
  }
  return `${formatEventDate(trimmed.slice(0, 10))} · ${formatTimeOfDay(trimmed)}`
}

const missingFields = computed<string[]>(() => {
  const entries: Array<[keyof CardDetails, string]> = [
    ['cardNumber', card.value.cardNumber],
    ['holderName', card.value.holderName],
    ['expiry', card.value.expiry],
    ['cvv', card.value.cvv],
  ]
  return entries.filter(([, value]) => value.trim() === '').map(([field]) => field)
})

onMounted(loadBooking)

onUnmounted(stopCountdown)

/** Reads the reservation and its event; also the retry target behind `Try again` (#324). */
async function loadBooking(): Promise<void> {
  loading.value = true
  errorMessage.value = null
  try {
    const loaded = await fetchBooking(bookingId)
    booking.value = loaded
    eventName.value = await loadEventName(loaded.eventId)
    if (payable.value && expiryEpochMs.value !== null) {
      startCountdown()
    }
  } catch (reason: unknown) {
    loadRetryable.value = isRetryableError(reason)
    errorMessage.value = messageOf(reason)
  } finally {
    loading.value = false
  }
}

async function loadEventName(eventId: number): Promise<string> {
  try {
    return (await fetchEvent(eventId)).name
  } catch {
    return `Event #${eventId}`
  }
}

/** The two answers that mean "this id is none of yours" and therefore never show a retry (3.4). */
function isNotFound(reason: unknown): boolean {
  return reason instanceof ApiError && (reason.status === 401 || reason.status === 404)
}

function messageOf(reason: unknown): string {
  if (isNotFound(reason)) {
    return NOT_FOUND_MESSAGE
  }
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return DETAILS_UNAVAILABLE
}

function startCountdown(): void {
  if (ticker !== null) {
    return
  }
  nowEpochMs.value = Date.now()
  ticker = setInterval(() => {
    nowEpochMs.value = Date.now()
    const expiry = expiryEpochMs.value
    if (expiry === null || remainingMs(expiry, nowEpochMs.value) <= 0) {
      stopCountdown()
    }
  }, COUNTDOWN_TICK_MS)
}

function stopCountdown(): void {
  if (ticker !== null) {
    clearInterval(ticker)
    ticker = null
  }
}

function isMissing(field: keyof CardDetails): boolean {
  return paymentSubmitted.value && missingFields.value.includes(field)
}

const REQUIRED_ERROR: Record<keyof CardDetails, string> = {
  cardNumber: 'Card number is required',
  holderName: 'Card holder is required',
  expiry: 'Expiry date is required',
  cvv: 'CVV is required',
}

/** The message a field shows once a submit has been attempted on it, `null` while it is fine. */
function errorFor(field: keyof CardDetails): string | null {
  return isMissing(field) ? REQUIRED_ERROR[field] : null
}

/** The card number as typed, with spaces every four digits - display only, never submitted. */
const groupedCardNumber = computed(() => groupCardNumber(card.value.cardNumber))

function onCardNumberInput(typed: string): void {
  card.value.cardNumber = cardDigits(typed)
}

/**
 * Posts the card once. A DECLINED answer is not an exception: the form stays filled and editable,
 * the returned reason is shown, and pressing pay again sends the next attempt (req 1.3).
 */
async function onPay(): Promise<void> {
  if (paying.value) {
    return
  }
  paymentSubmitted.value = true
  paymentError.value = null
  if (missingFields.value.length > 0) {
    return
  }
  paying.value = true
  try {
    const result = await payBooking(bookingId, {
      cardNumber: card.value.cardNumber.trim(),
      holderName: card.value.holderName.trim(),
      expiry: card.value.expiry.trim(),
      cvv: card.value.cvv.trim(),
    })
    if (result.status === 'DECLINED') {
      paymentError.value = result.reason ?? DECLINED_MESSAGE
      return
    }
    acceptedCard.value = result.cardLast4
    paymentCelebrated.value = true
    stopCountdown()
    markPaid()
    await reloadBooking()
  } catch (reason: unknown) {
    paymentError.value = paymentMessageOf(reason)
  } finally {
    paying.value = false
  }
  if (paymentCelebrated.value) {
    await revealSuccess()
  }
}

/**
 * Brings the confirmation to the top of the screen and gives it the focus (req 6.5): after pressing
 * pay the customer should not have to hunt for the answer or for the way to the tickets.
 */
async function revealSuccess(): Promise<void> {
  await nextTick()
  const element = successBlock.value
  if (element === null) {
    return
  }
  element.scrollIntoView({ block: 'start' })
  element.focus()
}

/** Shows the accepted payment at once, so the screen never claims the card is still due. */
function markPaid(): void {
  if (booking.value !== null) {
    booking.value = { ...booking.value, status: 'CONFIRMED' }
  }
}

/**
 * Re-reads the reservation so the status and the amount shown are always the server's. Two answers
 * are refused once a payment was accepted: a failure, which must not hide a paid reservation (N3),
 * and a stale `PENDING_PAYMENT`, which would offer the card form again for money already taken.
 */
async function reloadBooking(): Promise<void> {
  try {
    const fresh = await fetchBooking(bookingId)
    if (acceptedCard.value !== null && fresh.status === 'PENDING_PAYMENT') {
      return
    }
    booking.value = fresh
  } catch {
    // The payment is settled and the answer already said so; the next visit re-reads the server.
  }
}

function paymentMessageOf(reason: unknown): string {
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return UNAVAILABLE_MESSAGE
}

function onCancelClick(): void {
  paymentError.value = null
  cancelResult.value = null
  cancelling.value = true
}

function onCancelled(cancelled: Booking): void {
  stopCountdown()
  booking.value = cancelled
  cancelling.value = false
  cancelResult.value = CANCELLED_MESSAGE
}
</script>

<template>
  <section class="booking-details">
    <h2>Reservation</h2>

    <p v-if="loading" class="loading">Loading reservation...</p>
    <LoadError
      v-else-if="errorMessage !== null"
      :message="errorMessage"
      :retryable="loadRetryable"
      @retry="loadBooking"
    />

    <template v-else-if="booking">
      <div v-if="paymentCelebrated" ref="successBlock" class="payment-success" tabindex="-1">
        <Alert variant="success" class="payment-confirmed">
          Payment accepted, card ending {{ acceptedCard }}.
        </Alert>
        <RouterLink class="my-tickets-link" :to="`/my-reservations/${booking.id}/tickets`">
          My tickets
        </RouterLink>
      </div>

      <div v-else-if="expired" class="payment-expired">
        <p class="expired-message">{{ EXPIRED_MESSAGE }}</p>
        <RouterLink class="reseat-link" :to="`/events/${booking.eventId}/seats`">
          Choose seats again
        </RouterLink>
      </div>

      <p v-else-if="countdownText !== null" class="payment-headline">
        Reserved for you. Pay within <span
          class="payment-countdown"
          :class="{ 'is-urgent': countdownUrgent }"
          aria-live="off"
        >{{ countdownText }}</span> to keep your seats.
      </p>

      <p class="payment-announcement visually-hidden" role="status">{{ paymentAnnouncement }}</p>

      <TicketStub
        orientation="horizontal"
        class="reservation-ticket"
        :class="{ 'is-paid': paymentCelebrated }"
      >
        <div class="ticket-main">
          <div class="ticket-head">
            <EventPoster :event-id="String(booking.eventId)" :name="eventName" size="thumbnail" />
            <h3 class="event-name">{{ eventName }}</h3>
          </div>

          <dl class="reservation-details">
            <dt>Reservation number</dt>
            <dd class="booking-id">{{ booking.id }}</dd>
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
            <dt>Pay by</dt>
            <dd class="booking-expires">{{ formatExpiry(booking.expiresAt) }}</dd>
          </dl>

          <span v-if="paymentCelebrated" class="paid-stamp" aria-hidden="true">
            <BaseIcon name="check" :size="20" />
            Paid
          </span>
        </div>

        <template #stub>
          <p class="stub-caption">Amount</p>
          <p class="booking-amount">{{ formatPln(booking.amount) }}</p>
          <p class="stub-status">
            <StatusBadge class="booking-status" :status="booking.status" />
          </p>
        </template>
      </TicketStub>

      <form v-if="payable && !expired" class="payment-form" @submit.prevent="onPay">
        <h3>Pay {{ formatPln(booking.amount) }}</h3>

        <Alert v-if="paymentError !== null" variant="danger" class="payment-error">
          {{ paymentError }}
        </Alert>

        <FormField label="Card number" :error="errorFor('cardNumber')">
          <TextInput
            class="card-number"
            name="cardNumber"
            autocomplete="cc-number"
            inputmode="numeric"
            :model-value="groupedCardNumber"
            @update:model-value="onCardNumberInput"
          />
        </FormField>

        <FormField label="Card holder" :error="errorFor('holderName')">
          <TextInput
            class="card-holder"
            name="holderName"
            autocomplete="cc-name"
            v-model="card.holderName"
          />
        </FormField>

        <div class="card-row">
          <FormField label="Expiry (MM/YY)" :error="errorFor('expiry')">
            <TextInput
              class="card-expiry"
              name="expiry"
              autocomplete="cc-exp"
              placeholder="MM/YY"
              v-model="card.expiry"
            />
          </FormField>

          <FormField label="CVV" :error="errorFor('cvv')">
            <TextInput
              class="card-cvv"
              name="cvv"
              type="password"
              autocomplete="cc-csc"
              inputmode="numeric"
              v-model="card.cvv"
            />
          </FormField>
        </div>

        <BaseButton class="pay" type="submit" variant="primary" :pending="paying">
          {{ paying ? 'Paying...' : 'Pay now' }}
        </BaseButton>
      </form>

      <button
        v-if="cancellable"
        type="button"
        class="cancel-booking"
        @click="onCancelClick"
      >
        Cancel reservation
      </button>

      <p v-if="cancelResult !== null" class="success cancel-result" role="status">{{ cancelResult }}</p>

      <CancelBookingDialog
        v-if="cancelling"
        :booking="booking"
        @cancelled="onCancelled"
        @closed="cancelling = false"
      />

      <RouterLink
        v-if="booking.status === 'CONFIRMED' && !paymentCelebrated"
        class="my-tickets-link"
        :to="`/my-reservations/${booking.id}/tickets`"
      >
        My tickets
      </RouterLink>

      <RouterLink class="back-link" to="/my-reservations">Back to my reservations</RouterLink>
    </template>
  </section>
</template>

<style scoped>
/* The shell (#279) sizes the column from route meta, so no page max-width here. */
.ticket-head {
  align-items: center;
  display: flex;
  gap: var(--space-s);
  margin-bottom: var(--space-m);
}

.ticket-head .event-name {
  font-family: var(--font-heading);
  margin: 0;
}

.reservation-details {
  display: grid;
  gap: var(--space-2xs) var(--space-m);
  grid-template-columns: auto 1fr;
  margin: 0;
}

.reservation-details dt {
  font-weight: 600;
}

.reservation-details dd {
  margin: 0;
}

.booking-seats {
  list-style: none;
  margin: 0;
  padding: 0;
}

.booking-seat {
  display: flex;
  gap: var(--space-s);
}

/* The countdown is the one number that runs out (req 7.2): it lives in the call to action, which
   is the first thing in the content while a payment window is open (req 6.2). */
.payment-headline {
  font-family: var(--font-heading);
  font-size: 1.5rem;
  font-weight: 700;
  margin: 0 0 var(--space-m);
}

.payment-countdown {
  font-variant-numeric: tabular-nums;
}

.payment-countdown.is-urgent {
  border: 2px solid var(--color-background);
  border-radius: var(--radius-s);
  padding: var(--space-3xs) var(--space-xs);
  text-decoration: underline;
}

/* Only the two-step summary is a live region, never the ticking number (N3). */
.payment-announcement {
  margin: 0;
}

.visually-hidden {
  clip-path: inset(50%);
  height: 1px;
  overflow: hidden;
  position: absolute;
  white-space: nowrap;
  width: 1px;
}

/* The window ran out (req 6.4): no form to fail with, just the way back to the seat map. */
.payment-expired {
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-s);
  margin-bottom: var(--space-m);
  padding: var(--space-s);
}

.expired-message {
  color: var(--color-danger);
  font-family: var(--font-heading);
  font-size: 1.25rem;
  font-weight: 700;
  margin: 0 0 var(--space-s);
}

/* The confirmation is the top of the content and takes the focus there (req 6.5). */
.payment-success {
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
  margin-bottom: var(--space-m);
}

.payment-success:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.stub-caption {
  font-size: 0.8125rem;
  margin: 0;
}

.stub-status {
  margin: var(--space-s) 0 0;
}

.booking-amount {
  font-size: 1.25rem;
  font-variant-numeric: tabular-nums;
  font-weight: 700;
  margin: var(--space-2xs) 0 0;
}

/* The card form (req 7.3): number and holder across the column, expiry and CVV sharing a row. */
.payment-form {
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
  border-top: 1px solid var(--color-border-control);
  padding-top: var(--space-m);
  margin-bottom: var(--space-m);
}

.payment-form h3 {
  margin: 0;
}

.card-row {
  display: grid;
  gap: var(--space-m);
  grid-template-columns: 1fr 1fr;
}

.payment-form .pay {
  align-self: flex-start;
}

.cancel-booking {
  cursor: pointer;
  align-self: flex-start;
  margin-bottom: var(--space-m);
}

/* The answer to the cancel lives where the button was (#324), so the customer never has to look
   for it after the dialog closes. */
.cancel-result {
  color: var(--color-success);
  margin: 0 0 var(--space-m);
}

.error {
  color: var(--color-danger);
}

/* The success moment (req 7.5 of #260): the issued reservation settles and the PAID stamp presses
   in. Both run exactly one --motion-payment-success (1.5 s) and no more, in parallel and with no
   delay, so the whole moment - not just one of the two animations - never runs longer than the
   single cap the token stands for (12.1). `both` holds each element in the animation's own start
   and end state, so neither the card nor the stamp flashes an in-between frame first; the stamp
   keeps the transform it rests on, so the moment ends in exactly the state a reduced-motion visitor
   is given outright (12.3, and the fallback below). */
.reservation-ticket {
  margin-bottom: var(--space-l);
}

.reservation-ticket.is-paid {
  animation: reservation-issued var(--motion-payment-success) var(--easing-entrance) both;
}

.ticket-main {
  position: relative;
}

.paid-stamp {
  align-items: center;
  border: 3px solid var(--color-background);
  border-radius: var(--radius-s);
  color: var(--color-background);
  display: flex;
  font-family: var(--font-heading);
  font-size: 1.5rem;
  font-weight: 700;
  gap: var(--space-2xs);
  left: 50%;
  padding: var(--space-2xs) var(--space-m);
  pointer-events: none;
  position: absolute;
  text-transform: uppercase;
  top: 50%;
  transform: translate(-50%, -50%) rotate(-8deg);
  animation: paid-stamp-pressed var(--motion-payment-success) var(--easing-exit) both;
}

@keyframes reservation-issued {
  0% {
    transform: translateY(var(--space-s)) scale(0.97);
  }

  55% {
    transform: translateY(calc(var(--space-3xs) * -1)) scale(1.01);
  }

  100% {
    transform: translateY(0) scale(1);
  }
}

@keyframes paid-stamp-pressed {
  0% {
    opacity: 0;
    transform: translate(-50%, -50%) rotate(-8deg) scale(2.2);
  }

  60% {
    opacity: 1;
    transform: translate(-50%, -50%) rotate(-8deg) scale(0.94);
  }

  100% {
    opacity: 1;
    transform: translate(-50%, -50%) rotate(-8deg) scale(1);
  }
}

/* Reduced motion (12.3): the same finished moment appears instantly, with nothing in between
   (req 7.5). `styles/tokens.css` already switches every animation off; this repeats the switch for
   the two elements whose resting state is the paid ticket and a pressed stamp, so what a
   reduced-motion visitor sees is the settled moment rather than an unstyled card. */
@media (prefers-reduced-motion: reduce) {
  .reservation-ticket.is-paid,
  .paid-stamp {
    animation: none;
  }
}

/* The way to the tickets, and the way back to the seats (req 7.5, 6.4): a clear call-to-action,
   not a stray text link. */
.my-tickets-link,
.reseat-link {
  background-color: var(--color-accent);
  border: 1px solid var(--color-accent);
  border-radius: var(--radius-s);
  box-shadow: var(--shadow-sm);
  color: var(--color-background);
  display: inline-block;
  font-weight: 600;
  margin-bottom: var(--space-m);
  padding: var(--space-xs) var(--space-m);
  text-decoration: none;
}

.payment-success .my-tickets-link {
  align-self: flex-start;
  margin-bottom: 0;
}

.my-tickets-link:hover,
.reseat-link:hover {
  filter: brightness(1.12);
}

.my-tickets-link:focus-visible,
.reseat-link:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}
</style>
