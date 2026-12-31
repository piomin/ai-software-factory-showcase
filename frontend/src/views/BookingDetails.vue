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
import { formatPln } from '../utils/formatPrice'
import { formatCountdown, parseUtcDateTime, remainingMs } from '../utils/utcTime'

const NOT_FOUND_MESSAGE = 'We couldn\'t find that reservation'
/** Shown for 5xx, unparseable bodies and network failures (N3). */
const DETAILS_UNAVAILABLE = 'Reservation details are temporarily unavailable, please try again later'
const DECLINED_MESSAGE = 'The card was declined, please try another card'
const EXPIRED_MESSAGE = 'Payment window expired'
const COUNTDOWN_TICK_MS = 1000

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
      <dl class="reservation-details">
        <dt>Reservation number</dt>
        <dd class="booking-id">{{ booking.id }}</dd>
        <dt>Event</dt>
        <dd class="event-name">{{ eventName }}</dd>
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
        <dt>Status</dt>
        <dd class="booking-status">{{ booking.status }}</dd>
        <dt>Amount</dt>
        <dd class="booking-amount">{{ formatPln(booking.amount) }}</dd>
        <dt>Pay by</dt>
        <dd class="booking-expires">
          <span v-if="countdown !== null" class="booking-countdown">{{ countdown }}</span>
          <span v-else>{{ booking.expiresAt ?? '-' }}</span>
        </dd>
      </dl>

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
.booking-details {
  max-width: 480px;
  margin: 0 auto;
}

.reservation-details {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 0.25rem 1rem;
  margin-bottom: 1.5rem;
}

.reservation-details dt {
  font-weight: 600;
}

.reservation-details dd {
  margin: 0;
}

.booking-seats {
  list-style: none;
  padding: 0;
  margin: 0;
}

.booking-seat {
  display: flex;
  gap: 0.75rem;
}

.booking-countdown {
  font-variant-numeric: tabular-nums;
}

.payment-form {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
  border-top: 1px solid #ddd;
  padding-top: 1rem;
  margin-bottom: 1rem;
}

.payment-form h3 {
  margin: 0 0 0.25rem;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
}

.field input {
  padding: 0.35rem;
}

.pay,
.cancel-booking {
  cursor: pointer;
  align-self: flex-start;
}

.cancel-booking {
  margin-bottom: 1rem;
}

.error {
  color: #b00020;
}

.success {
  color: #1b7f3a;
}
</style>
