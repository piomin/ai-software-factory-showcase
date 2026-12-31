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
 * prominent on the coupon and switches to an emphasised style once under two minutes are left.
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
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
import CancelBookingDialog from '../components/CancelBookingDialog.vue'
import EventPoster from '../components/ui/EventPoster.vue'
import StatusBadge from '../components/ui/StatusBadge.vue'
import TicketStub from '../components/ui/TicketStub.vue'
import { formatEventDate, formatPln, formatTimeOfDay, MISSING_TEXT } from '../utils/format'
import { formatCountdown, parseUtcDateTime, remainingMs } from '../utils/utcTime'

const NOT_FOUND_MESSAGE = 'We couldn\'t find that reservation'
/** Shown for 5xx, unparseable bodies and network failures (N3). */
const DETAILS_UNAVAILABLE = 'Reservation details are temporarily unavailable, please try again later'
const DECLINED_MESSAGE = 'The card was declined, please try another card'
const EXPIRED_MESSAGE = 'Payment window expired'
const COUNTDOWN_TICK_MS = 1000
/** Below this much time left the countdown switches to its emphasised style (req 7.2). */
const URGENT_WINDOW_MS = 2 * 60 * 1000

const route = useRoute()
const bookingId = Number(route.params.id)

const booking = ref<Booking | null>(null)
const eventName = ref('')
const loading = ref(true)
const errorMessage = ref<string | null>(null)

const card = ref<CardDetails>({ cardNumber: '', holderName: '', expiry: '', cvv: '' })
const paying = ref(false)
const paymentSubmitted = ref(false)
const paymentError = ref<string | null>(null)
const acceptedCard = ref<string | null>(null)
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
 * Countdown of the payment window, `null` when there is nothing to count down. A window that ran
 * out is still the service's decision: the card form stays and the payment endpoint answers 409.
 */
const countdown = computed<string | null>(() => {
  const expiry = expiryEpochMs.value
  if (expiry === null) {
    return null
  }
  const left = remainingMs(expiry, nowEpochMs.value)
  return left <= 0 ? EXPIRED_MESSAGE : `${formatCountdown(left)} left`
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

onMounted(async () => {
  loading.value = true
  try {
    const loaded = await fetchBooking(bookingId)
    booking.value = loaded
    eventName.value = await loadEventName(loaded.eventId)
    if (payable.value && expiryEpochMs.value !== null) {
      startCountdown()
    }
  } catch (reason: unknown) {
    errorMessage.value = messageOf(reason)
  } finally {
    loading.value = false
  }
})

onUnmounted(stopCountdown)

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
    stopCountdown()
    markPaid()
    await reloadBooking()
  } catch (reason: unknown) {
    paymentError.value = paymentMessageOf(reason)
  } finally {
    paying.value = false
  }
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
  cancelling.value = true
}

function onCancelled(cancelled: Booking): void {
  stopCountdown()
  booking.value = cancelled
  cancelling.value = false
}
</script>

<template>
  <section class="booking-details">
    <h2>Reservation</h2>

    <p v-if="loading" class="loading">Loading reservation...</p>
    <p v-else-if="errorMessage" class="error load-error" role="alert">{{ errorMessage }}</p>

    <template v-else-if="booking">
      <TicketStub orientation="horizontal" class="reservation-ticket">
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
          <dd class="booking-expires">
            <span
              v-if="countdown !== null"
              class="booking-countdown"
              :class="{ 'is-urgent': countdownUrgent }"
            >{{ countdown }}</span>
            <span v-else>{{ formatExpiry(booking.expiresAt) }}</span>
          </dd>
        </dl>

        <template #stub>
          <p class="stub-caption">Amount</p>
          <p class="booking-amount">{{ formatPln(booking.amount) }}</p>
          <p class="stub-status">
            <StatusBadge class="booking-status" :status="booking.status" />
          </p>
        </template>
      </TicketStub>

      <p v-if="acceptedCard !== null" class="success payment-confirmed" role="status">
        Payment accepted, card ending {{ acceptedCard }}.
      </p>

      <form v-if="payable" class="payment-form" @submit.prevent="onPay">
        <h3>Pay {{ formatPln(booking.amount) }}</h3>

        <p v-if="paymentError !== null" class="error payment-error" role="alert">{{ paymentError }}</p>

        <div class="field">
          <label for="card-number">Card number</label>
          <input
            id="card-number"
            v-model="card.cardNumber"
            class="card-number"
            name="cardNumber"
            type="text"
            autocomplete="cc-number"
            inputmode="numeric"
          />
          <p v-if="isMissing('cardNumber')" class="error field-error">Card number is required</p>
        </div>

        <div class="field">
          <label for="card-holder">Card holder</label>
          <input
            id="card-holder"
            v-model="card.holderName"
            class="card-holder"
            name="holderName"
            type="text"
            autocomplete="cc-name"
          />
          <p v-if="isMissing('holderName')" class="error field-error">Card holder is required</p>
        </div>

        <div class="field">
          <label for="card-expiry">Expiry (MM/YY)</label>
          <input
            id="card-expiry"
            v-model="card.expiry"
            class="card-expiry"
            name="expiry"
            type="text"
            autocomplete="cc-exp"
            placeholder="MM/YY"
          />
          <p v-if="isMissing('expiry')" class="error field-error">Expiry date is required</p>
        </div>

        <div class="field">
          <label for="card-cvv">CVV</label>
          <input
            id="card-cvv"
            v-model="card.cvv"
            class="card-cvv"
            name="cvv"
            type="password"
            autocomplete="cc-csc"
            inputmode="numeric"
          />
          <p v-if="isMissing('cvv')" class="error field-error">CVV is required</p>
        </div>

        <button type="submit" class="pay" :disabled="paying">Pay now</button>
      </form>

      <button
        v-if="cancellable"
        type="button"
        class="cancel-booking"
        @click="onCancelClick"
      >
        Cancel reservation
      </button>

      <CancelBookingDialog
        v-if="cancelling"
        :booking="booking"
        @cancelled="onCancelled"
        @closed="cancelling = false"
      />

      <RouterLink
        v-if="booking.status === 'CONFIRMED'"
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
.reservation-ticket {
  margin-bottom: var(--space-l);
}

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

/* The countdown is the one number on the ticket that runs out (req 7.2). */
.booking-countdown {
  font-size: 1.25rem;
  font-variant-numeric: tabular-nums;
  font-weight: 700;
}

.booking-countdown.is-urgent {
  border: 2px solid var(--color-background);
  border-radius: var(--radius-s);
  padding: var(--space-3xs) var(--space-xs);
  text-decoration: underline;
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

.payment-form {
  display: flex;
  flex-direction: column;
  gap: var(--space-xs);
  border-top: 1px solid var(--color-border-control);
  padding-top: var(--space-m);
  margin-bottom: var(--space-m);
}

.payment-form h3 {
  margin: 0 0 var(--space-2xs);
}

.field {
  display: flex;
  flex-direction: column;
  gap: var(--space-2xs);
}

.field input {
  padding: var(--space-2xs);
}

.pay,
.cancel-booking {
  cursor: pointer;
  align-self: flex-start;
}

.cancel-booking {
  margin-bottom: var(--space-m);
}

.error {
  color: var(--color-danger);
}

.success {
  color: var(--color-success);
}
</style>
