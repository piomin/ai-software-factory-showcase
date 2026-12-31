<script setup lang="ts">
/**
 * Seat map screen (req 3.2/3.3, 6.1-6.4): renders every sector with its price and all its seats
 * grouped by row. Each seat is a real button so it is keyboard reachable; status is conveyed with a
 * distinct symbol and a text marker (and the accessible label) so it never depends on colour alone
 * (3.2). Free seats toggle the selection, held and sold seats are rendered disabled (6.3). The
 * summary lists the selected seats, their total and a reserve action that is disabled for 0 or more
 * than 10 seats; a 409 from the booking shows the server message plus the conflicting seats and
 * reloads the map (3.3/6.4). Once the reservation is placed, {@link BookingSummary} shows the status,
 * expiry, booked seats and total, reading the authoritative copy back from the booking API (4.5/6.5).
 * A selected free seat gets a distinct class, symbol and text so it never looks like a free one and
 * a second click restores the free look (1.1/1.2); a legend explains all four states (1.3), hovering
 * or focusing a free seat exposes row, number and price and a polite live region announces selection
 * changes (N2/N3).
 *
 * A header names the event the map belongs to - name, date and venue read from the event API - with a
 * link back to the event list (1.5). When the loaded event is not bookable (FINISHED, CANCELLED, DRAFT
 * or sold out) a clear message replaces the reserve action and every seat button is disabled, so the
 * customer learns about a finished event before trying to reserve (1.6). An event that fails to load
 * only degrades the header: the map stays usable and the header offers a retry.
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { useSeatMap } from '../composables/useSeatMap'
import { fetchBooking, type Booking } from '../api/bookings'
import { ApiError, fetchEvent, type Event } from '../api/events'
import { formatPln } from '../utils/formatPrice'
import { formatEventDate } from '../utils/format'
import BookingSummary from './BookingSummary.vue'
import type { Seat, SeatStatus } from '../api/seats'

/** Shown for 5xx, unparseable bodies and network failures while reading the event (N3). */
const EVENT_UNAVAILABLE = 'Event details are temporarily unavailable, please try again later'

const route = useRoute()
const eventId = Number(route.params.eventId)

const {
  sectors,
  seats,
  loading,
  loadError,
  selectedSeats,
  total,
  canReserve,
  reserving,
  reserveError,
  unavailableSeats,
  created,
  load,
  isSelected,
  toggleSeat,
  reserve,
} = useSeatMap(eventId)

const customerName = ref('')

/** Authoritative copy of the booking shown in the confirmation; starts from the created one. */
const confirmation = ref<Booking | null>(null)

const event = ref<Event | null>(null)
const eventLoading = ref(true)
const eventError = ref<string | null>(null)

/** Loads (or reloads after a failure) the event shown in the header; a failure never hides the map. */
async function loadEvent(): Promise<void> {
  eventLoading.value = true
  eventError.value = null
  try {
    event.value = await fetchEvent(eventId)
  } catch (reason: unknown) {
    eventError.value = eventErrorMessage(reason)
  } finally {
    eventLoading.value = false
  }
}

onMounted(loadEvent)

function eventErrorMessage(reason: unknown): string {
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return EVENT_UNAVAILABLE
}

/**
 * Non-empty when the loaded event can no longer be booked (1.6); it is the single guard the seat
 * buttons, the selection handlers and the reserve action check. Empty while the event is still
 * loading or failed to load - then nothing is known against booking, so the map stays usable.
 */
const notBookableMessage = computed(() => {
  if (event.value === null) {
    return ''
  }
  if (event.value.status === 'FINISHED') {
    return 'This event is finished'
  }
  if (event.value.status === 'CANCELLED') {
    return 'This event is cancelled'
  }
  if (event.value.status === 'DRAFT') {
    return 'This event is not on sale yet'
  }
  if (event.value.availableTickets === 0) {
    return 'This event is sold out'
  }
  return ''
})

const STATUS_LABEL: Record<SeatStatus, string> = {
  FREE: 'Free',
  HELD: 'Held',
  SOLD: 'Sold',
}

const STATUS_SYMBOL: Record<SeatStatus, string> = {
  FREE: '\u25CB',
  HELD: '\u25D0',
  SOLD: '\u25CF',
}

/** Marker of a locally selected free seat; differs from every status symbol, not only in colour. */
const SELECTED_SYMBOL = '\u2713'

const SELECTED_LABEL = 'Selected'

/** The four states shown in the legend, with the very symbols and labels the seats use. */
const LEGEND: ReadonlyArray<{ symbol: string; label: string }> = [
  { symbol: STATUS_SYMBOL.FREE, label: STATUS_LABEL.FREE },
  { symbol: SELECTED_SYMBOL, label: SELECTED_LABEL },
  { symbol: STATUS_SYMBOL.HELD, label: STATUS_LABEL.HELD },
  { symbol: STATUS_SYMBOL.SOLD, label: STATUS_LABEL.SOLD },
]

/** The free seat currently hovered or focused; one shared ref keeps updates cheap on large maps. */
const inspectedSeat = ref<Seat | null>(null)

/** Text read out by screen readers whenever the selection changes (polite live region). */
const announcement = ref('')

function isSelectedFree(seat: Seat): boolean {
  return seat.status === 'FREE' && isSelected(seat.id)
}

function seatSymbol(seat: Seat): string {
  return isSelectedFree(seat) ? SELECTED_SYMBOL : STATUS_SYMBOL[seat.status]
}

function seatStatusText(seat: Seat): string {
  return isSelectedFree(seat) ? SELECTED_LABEL : STATUS_LABEL[seat.status]
}

/** Hover/focus tooltip of a selectable seat; disabled seats get none. */
function seatTitle(seat: Seat): string | undefined {
  if (seat.status !== 'FREE') {
    return undefined
  }
  return `Row ${seat.row}, Seat ${seat.number}, ${formatPln(seat.price)}`
}

/** Sectors with their seats grouped, in order, into rows for rendering. */
const layout = computed(() =>
  sectors.value.map((sector) => {
    const rows = new Map<string, Seat[]>()
    for (const seat of seats.value) {
      if (seat.sectorId !== sector.id) {
        continue
      }
      const bucket = rows.get(seat.row)
      if (bucket === undefined) {
        rows.set(seat.row, [seat])
      } else {
        bucket.push(seat)
      }
    }
    return { sector, rows: [...rows.entries()].map(([row, rowSeats]) => ({ row, seats: rowSeats })) }
  }),
)

function seatLabel(seat: Seat): string {
  return `${seat.sectorName}, Row ${seat.row}, Seat ${seat.number}, ${seatStatusText(seat)}, ${formatPln(seat.price)}`
}

function unavailableLabel(seat: { sectorName: string; row: string; number: number; status: string }): string {
  return `${seat.sectorName}, Row ${seat.row}, Seat ${seat.number} (${seat.status})`
}

/** A seat is only clickable while it is free and the event can still be booked (1.6). */
function seatDisabled(seat: Seat): boolean {
  return seat.status !== 'FREE' || notBookableMessage.value !== ''
}

function onSeatClick(seat: Seat): void {
  if (notBookableMessage.value !== '') {
    return
  }
  const wasSelected = isSelected(seat.id)
  toggleSeat(seat)
  if (seat.status !== 'FREE') {
    return
  }
  announcement.value = `${wasSelected ? 'Removed' : 'Selected'} ${seat.sectorName}, Row ${seat.row}, Seat ${seat.number}, ${formatPln(seat.price)}`
}

/** Surfaces row, number and price of a selectable seat while it is hovered or focused. */
function inspectSeat(seat: Seat): void {
  if (seat.status !== 'FREE' || notBookableMessage.value !== '') {
    return
  }
  inspectedSeat.value = seat
}

function clearInspectedSeat(): void {
  inspectedSeat.value = null
}

async function onReserve(): Promise<void> {
  if (notBookableMessage.value !== '') {
    return
  }
  const placed = await reserve(customerName.value)
  if (placed === null) {
    return
  }
  confirmation.value = placed
  try {
    confirmation.value = await fetchBooking(placed.id)
  } catch {
    // The confirmation keeps the booking returned by the reservation call.
  }
}
</script>

<template>
  <section class="seat-map">
    <header class="event-header">
      <RouterLink class="back-link" to="/">Back to events</RouterLink>
      <p v-if="eventLoading" class="event-loading">Loading event...</p>
      <template v-else-if="eventError !== null">
        <p class="error event-error" role="alert">Error: {{ eventError }}</p>
        <button class="event-retry" type="button" @click="loadEvent">Retry</button>
      </template>
      <div v-else-if="event !== null" class="event-summary">
        <h2 class="event-name">{{ event.name }}</h2>
        <p class="event-meta">
          <span class="event-date">{{ formatEventDate(event.date) }}</span>
          <span class="event-venue">{{ event.venue }}</span>
        </p>
      </div>
    </header>

    <p v-if="loading" class="loading">Loading seat map...</p>
    <template v-else-if="loadError">
      <p class="error load-error" role="alert">Error: {{ loadError }}</p>
      <button class="retry" type="button" @click="load">Retry</button>
    </template>

    <template v-else>
      <p v-if="reserveError" class="error reserve-error" role="alert">{{ reserveError }}</p>
      <ul v-if="unavailableSeats.length > 0" class="unavailable-seats" role="alert">
        <li v-for="seat in unavailableSeats" :key="`u-${seat.id}`" class="unavailable-seat">
          {{ unavailableLabel(seat) }}
        </li>
      </ul>

      <p v-if="notBookableMessage !== ''" class="event-not-bookable" role="alert">{{ notBookableMessage }}</p>

      <h3 class="map-heading">Choose seats</h3>

      <div class="map-header">
        <button class="refresh" type="button" :disabled="loading" @click="load">Refresh</button>
      </div>

      <ul class="legend" aria-label="Seat states">
        <li v-for="item in LEGEND" :key="item.label" class="legend-item">
          <span class="legend-symbol" :class="`legend-symbol--${item.label.toLowerCase()}`" aria-hidden="true">{{ item.symbol }}</span>
          <span class="legend-label">{{ item.label }}</span>
        </li>
      </ul>

      <p v-if="inspectedSeat !== null" class="seat-details">
        {{ inspectedSeat.sectorName }} &middot; Row {{ inspectedSeat.row }} &middot; Seat {{ inspectedSeat.number }} &middot; {{ formatPln(inspectedSeat.price) }}
      </p>

      <div v-if="created === null">
        <div v-for="group in layout" :key="group.sector.id" class="sector">
          <h3 class="sector-header">
            <span class="sector-name">{{ group.sector.name }}</span>
            <span class="sector-price">{{ formatPln(group.sector.price) }}</span>
          </h3>
          <div v-for="row in group.rows" :key="row.row" class="seat-row">
            <span class="row-label">Row {{ row.row }}</span>
            <button
              v-for="seat in row.seats"
              :key="seat.id"
              class="seat"
              :class="[`seat--${seat.status.toLowerCase()}`, { 'seat--selected': isSelectedFree(seat) }]"
              type="button"
              :disabled="seatDisabled(seat)"
              :aria-pressed="isSelected(seat.id)"
              :aria-label="seatLabel(seat)"
              :title="seatTitle(seat)"
              @click="onSeatClick(seat)"
              @keydown.enter.prevent="onSeatClick(seat)"
              @keydown.space.prevent="onSeatClick(seat)"
              @mouseenter="inspectSeat(seat)"
              @mouseleave="clearInspectedSeat"
              @focus="inspectSeat(seat)"
              @blur="clearInspectedSeat"
            >
              <span class="seat-symbol" aria-hidden="true">{{ seatSymbol(seat) }}</span>
              <span class="seat-number">{{ seat.number }}</span>
              <span class="seat-status">{{ seatStatusText(seat) }}</span>
            </button>
          </div>
        </div>

        <aside class="summary">
          <h3>Selection</h3>
          <ul class="selected-seats">
            <li v-for="seat in selectedSeats" :key="seat.id" class="selected-seat">
              <span class="selected-sector">{{ seat.sectorName }}</span>
              <span class="selected-row">Row {{ seat.row }}</span>
              <span class="selected-number">Seat {{ seat.number }}</span>
              <span class="selected-price">{{ formatPln(seat.price) }}</span>
            </li>
          </ul>
          <p class="total">Total: {{ formatPln(total) }}</p>
          <p class="selection-announcement" role="status">{{ announcement }}</p>

          <template v-if="notBookableMessage === ''">
            <label for="customer-name">Customer name</label>
            <input id="customer-name" v-model="customerName" name="customerName" type="text" />

            <button
              class="reserve"
              type="button"
              :disabled="!canReserve || reserving"
              @click="onReserve"
            >
              Reserve seats
            </button>
          </template>
        </aside>
      </div>

      <section v-else-if="confirmation !== null" class="confirmation">
        <h3>Reservation placed</h3>
        <BookingSummary :booking="confirmation" />
        <RouterLink class="reservation-link" :to="`/bookings/${confirmation.id}`">View reservation</RouterLink>
      </section>
    </template>
  </section>
</template>

<style scoped>
.seat-map {
  max-width: 900px;
  margin: 0 auto;
}

.event-header {
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
  margin-bottom: 1.5rem;
}

.event-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 0.75rem;
  margin: 0;
  color: #444;
}

.event-name {
  margin: 0;
}

.event-not-bookable {
  color: #b00020;
  font-weight: 600;
}

.map-header {
  margin-bottom: 1rem;
}

.sector {
  margin-bottom: 1.5rem;
}

.sector-header {
  display: flex;
  justify-content: space-between;
  gap: 1rem;
  margin-bottom: 0.5rem;
}

.seat-row {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  margin-bottom: 0.25rem;
}

.row-label {
  min-width: 4rem;
  font-weight: 600;
}

.seat {
  display: inline-flex;
  flex-direction: column;
  align-items: center;
  min-width: 3rem;
  padding: 0.25rem 0.5rem;
  border: 2px solid #444;
  border-radius: 4px;
  background: #fff;
  cursor: pointer;
}

.seat:disabled {
  cursor: not-allowed;
}

.seat--free {
  border-color: #1b7f3a;
}

.seat--held {
  border-color: #b58900;
  background: #fff7e0;
}

.seat--sold {
  border-color: #888;
  background: #e6e6e6;
  color: #666;
}

.seat--free:not(:disabled):hover,
.seat--free:not(:disabled):focus-visible {
  border-color: #14532d;
  background: #d7f0dd;
  box-shadow: 0 0 0 2px rgba(20, 83, 45, 0.45);
}

/* Defined after the status classes so the selected seat clearly overrides the free fill. */
.seat--selected {
  border-color: #0f3d21;
  background: #14532d;
  color: #fff;
  outline: 2px solid #0f3d21;
  outline-offset: 1px;
}

.legend {
  display: flex;
  flex-wrap: wrap;
  gap: 1rem;
  margin: 0 0 0.5rem;
  padding: 0;
  list-style: none;
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 0.35rem;
}

.legend-symbol {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 1.5rem;
  padding: 0.1rem 0.25rem;
  border: 2px solid #444;
  border-radius: 4px;
}

.legend-symbol--free {
  border-color: #1b7f3a;
}

.legend-symbol--selected {
  border-color: #0f3d21;
  background: #14532d;
  color: #fff;
}

.legend-symbol--held {
  border-color: #b58900;
  background: #fff7e0;
}

.legend-symbol--sold {
  border-color: #888;
  background: #e6e6e6;
  color: #666;
}

.seat-details {
  min-height: 1.25rem;
  margin: 0 0 1rem;
  font-weight: 600;
}

.seat-status {
  font-size: 0.65rem;
  text-transform: uppercase;
}

.summary {
  margin-top: 1.5rem;
  padding: 1rem;
  border: 1px solid #ddd;
  border-radius: 4px;
}

.selected-seats {
  list-style: none;
  padding: 0;
  margin: 0 0 0.5rem;
}

.selected-seat {
  display: flex;
  gap: 0.75rem;
}

.total {
  font-weight: 600;
}

.unavailable-seats {
  color: #b00020;
}

.error {
  color: #b00020;
}

.confirmation {
  padding: 1rem;
  border: 1px solid #1b7f3a;
  border-radius: 4px;
}

.confirmation dd {
  margin: 0;
}
</style>
