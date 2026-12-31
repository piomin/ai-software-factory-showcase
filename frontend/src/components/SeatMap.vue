<script setup lang="ts">
/**
 * Seat map screen (req 3.2/3.3, 6.1-6.4): renders every sector with its price and all its seats
 * grouped by row. Each seat is a real button so it is keyboard reachable; status is conveyed with a
 * distinct symbol and a text marker (and the accessible label) so it never depends on colour alone
 * (3.2). Free seats toggle the selection, held and sold seats are rendered disabled (6.3). The
 * summary is a persistent panel beside the map (a fixed bottom bar on phones): it shows the number
 * of selected seats, the total and the reserve action, lists every selected seat with a remove
 * control plus a "Clear all", and whenever the button is disabled the reason is rendered next to it
 * (1.4, 2.1-2.7). Clicking an 11th seat is refused by the composable and the limit message reaches
 * the polite live region (1.4). A 409 from the booking shows the server message plus the conflicting
 * seats and reloads the map (3.3/6.4). Once the reservation is placed, {@link BookingSummary} shows
 * the status, expiry, booked seats and total, reading the authoritative copy back from the booking
 * API (4.5/6.5). While the reservation request is in flight the button says "Reserving..." instead of
 * "Reserve seats" and is marked busy, and the whole screen is locked for editing: a repeated click
 * reaches neither the API nor the composable, and seat clicks, the per-seat remove controls and
 * "Clear all" are ignored so the payload cannot change under the request (4.6/8.3).
 * A selected free seat gets a distinct class, symbol and text so it never looks like a free one and
 * a second click restores the free look (1.1/1.2); a legend explains all four states (1.3), hovering
 * or focusing a free seat exposes row, number and price and a polite live region announces selection
 * changes (N2/N3). The conflict feedback renders in the summary right below the "Reserve seats"
 * button, where the customer reads it with the updated total and can retry at once (4.2/4.3): a 409
 * names each lost seat through {@link unavailableSeats} and a reload that pruned selected seats
 * names them through {@link prunedSeats}; both also reach the polite live region with the new total
 * (N3). Refreshing the map never replaces the rendered grid: the placeholder shows only
 * for the first load, while later loads keep the current seats, the scroll position, the focus and
 * the selection on screen; a failing refresh keeps the last known map and offers "Try again" next to
 * the still-visible conflict message (4.1/4.4). The grid collapses into a single tab stop with a roving tabindex: Tab lands on
 * exactly one seat and never has to cross every seat on the way to the summary; arrow keys move the
 * focus between seats (free seats only, gaps skipped), Home/End go to the first/last free seat of
 * the row and Enter/Space toggle the seat in focus (req 3.4, N3).
 * On large plans (more than 20 rows across all sectors) a jump control above the map offers a sector
 * and a row select plus a "Go" action that scrolls the sector's own scroll container to the row and
 * moves the roving focus to its first seat; smaller plans never show it (req 3.3).
 *
 * On phones the seat grid scrolls inside its own container (`.seat-grid-scroll`, overflow-x: auto) so
 * the page itself never scrolls sideways from 360 to 1920 px; the row labels stay pinned to the left
 * while the grid scrolls and every seat is at least a 24x24 px touch target (2.6, 3.1, 3.2, N4). The
 * map area reserves bottom space and seats carry a scroll-margin so the fixed bottom summary bar never
 * hides the last row, a focused seat or a message.
 *
 * A header names the event the map belongs to - name, date and venue read from the event API - with a
 * link back to the event list (1.5). When the loaded event is not bookable (FINISHED, CANCELLED, DRAFT
 * or sold out) a clear message replaces the reserve action and every seat button is disabled, so the
 * customer learns about a finished event before trying to reserve (1.6). An event that fails to load
 * only degrades the header: the map stays usable and the header offers a retry.
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'

import { resolveSeatFocus, useSeatMap, type SeatNavigationKey } from '../composables/useSeatMap'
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
  refreshing,
  loadError,
  refreshError,
  selectedSeats,
  total,
  canReserve,
  reserveDisabledReason,
  reserveButtonLabel,
  limitWarning,
  reserving,
  reserveError,
  unavailableSeats,
  prunedSeats,
  created,
  load,
  isSelected,
  toggleSeat,
  clearSelection,
  reserve,
} = useSeatMap(eventId)

/** Whether the seat list is expanded inside the fixed bottom bar on phones (<=480px). */
const summaryOpen = ref(false)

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

function describeSeat(seat: { sectorName: string; row: string; number: number }): string {
  return `${seat.sectorName}, Row ${seat.row}, Seat ${seat.number}`
}

// Politely announces seats lost to a 409 or to a reload prune, together with the new total (N3).
watch([unavailableSeats, prunedSeats], ([conflicts, lost]) => {
  if (conflicts.length === 0 && lost.length === 0) {
    return
  }
  const names = [...conflicts, ...lost].map(describeSeat).join(', ')
  announcement.value =
    selectedSeats.value.length > 0
      ? `We could not keep ${names}; they are no longer available. New total: ${formatPln(total.value)}`
      : `We could not keep ${names}; they are no longer available and your selection is now empty.`
})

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

/** Plans with more rows than this get the jump control; smaller ones stay uncluttered (req 3.3). */
const ROW_JUMP_THRESHOLD = 20

/** Rows shown across all sectors; the row count the jump control threshold is measured against. */
const totalRows = computed(() => layout.value.reduce((sum, group) => sum + group.rows.length, 0))

const showJumpControl = computed(() => totalRows.value > ROW_JUMP_THRESHOLD)

const jumpSectorId = ref<number | null>(null)

const jumpRow = ref('')

/** The sector the row select and the jump act on; the first one until the customer picks another. */
const jumpSector = computed(
  () => layout.value.find((group) => group.sector.id === jumpSectorId.value) ?? layout.value[0] ?? null,
)

/** Rows of {@link jumpSector}; the options of the row select. */
const jumpRows = computed(() => jumpSector.value?.rows ?? [])

// Keeps the selects consistent: a newly chosen sector (or a reload) resets to its first row.
watch(jumpRows, (rows) => {
  if (!rows.some((row) => row.row === jumpRow.value)) {
    jumpRow.value = rows[0]?.row ?? ''
  }
})

/** Root element the jump control queries the sector grids through. */
const mapRoot = ref<HTMLElement | null>(null)

/**
 * Scrolls the chosen sector's own scroll container to the chosen row and moves the roving focus to
 * its first seat (the first free one, or its first seat when none is free) - req 3.3: on large
 * plans the customer reaches a row without tabbing or arrowing across the whole grid.
 */
async function jumpToRow(): Promise<void> {
  const group = jumpSector.value
  if (group === null || jumpRow.value === '') {
    return
  }
  const row = group.rows.find((candidate) => candidate.row === jumpRow.value)
  if (row === undefined) {
    return
  }
  const target = row.seats.find((seat) => seat.status === 'FREE') ?? row.seats[0]
  if (target === undefined) {
    return
  }
  activeSeatId.value = target.id
  await nextTick()
  const container = mapRoot.value?.querySelector(`.sector[data-sector-id="${group.sector.id}"] .seat-grid-scroll`)
  if (!(container instanceof HTMLElement)) {
    return
  }
  const rowElement = container.querySelector(`.seat-row[data-row="${row.row}"]`)
  if (rowElement instanceof HTMLElement) {
    rowElement.scrollIntoView({ block: 'nearest', inline: 'start' })
  }
  const seatElement = container.querySelector(`[data-seat-id="${target.id}"]`)
  if (seatElement instanceof HTMLElement) {
    seatElement.focus()
  }
}

/** The seat the arrow keys last moved to; the grid collapses into this single tab stop (req 3.4). */
const activeSeatId = ref<number | null>(null)

/**
 * The only seat rendered with tabindex=0: the arrow-key target while it is still free, otherwise
 * the first free seat of the whole map (or the very first seat when none is free), so exactly one
 * seat is always tabbable and Tab continues straight to the summary.
 */
const tabbableSeatId = computed(() => {
  const current = activeSeatId.value
  if (current !== null && seats.value.some((seat) => seat.id === current && seat.status === 'FREE')) {
    return current
  }
  return seats.value.find((seat) => seat.status === 'FREE')?.id ?? seats.value[0]?.id ?? null
})

function seatLabel(seat: Seat): string {
  return `${seat.sectorName}, Row ${seat.row}, Seat ${seat.number}, ${seatStatusText(seat)}, ${formatPln(seat.price)}`
}

function unavailableLabel(seat: { sectorName: string; row: string; number: number; status: string }): string {
  return `${seat.sectorName}, Row ${seat.row}, Seat ${seat.number} (${seat.status})`
}

/**
 * A seat is clickable only while it is free and the event can still be booked (1.6); it is locked
 * while a reservation is in flight so the selection cannot change under the running request (4.6/8.3).
 */
function seatDisabled(seat: Seat): boolean {
  return seat.status !== 'FREE' || notBookableMessage.value !== '' || reserving.value
}

function onSeatClick(seat: Seat): void {
  if (notBookableMessage.value !== '' || reserving.value) {
    return
  }
  const wasSelected = isSelected(seat.id)
  toggleSeat(seat)
  if (seat.status !== 'FREE') {
    return
  }
  if (limitWarning.value !== null) {
    announcement.value = limitWarning.value
    return
  }
  announcement.value = `${wasSelected ? 'Removed' : 'Selected'} ${seat.sectorName}, Row ${seat.row}, Seat ${seat.number}, ${formatPln(seat.price)}`
}

/**
 * The one keydown handler of the seat grid (req 3.4): Enter/Space toggle the seat they were
 * pressed on, the arrow keys and Home/End move the roving focus to the seat
 * {@link resolveSeatFocus} picks. Keys the grid does not own are left to the browser.
 */
async function onGridKeydown(event: KeyboardEvent): Promise<void> {
  const seat = seatFromEventTarget(event)
  if (seat === null) {
    return
  }
  if (event.key === 'Enter' || event.key === ' ') {
    event.preventDefault()
    onSeatClick(seat)
    return
  }
  const key = navigationKey(event.key)
  if (key === null) {
    return
  }
  const grid = event.currentTarget instanceof HTMLElement ? event.currentTarget : null
  const group = layout.value.find((entry) => entry.sector.id === seat.sectorId)
  if (grid === null || group === undefined) {
    return
  }
  const target = resolveSeatFocus(group.rows, seat, key)
  if (target === null) {
    return
  }
  event.preventDefault()
  activeSeatId.value = target.id
  await nextTick()
  const element = grid.querySelector(`[data-seat-id="${target.id}"]`)
  if (element instanceof HTMLElement) {
    element.focus()
  }
}

/** The seat a grid key event originated from, found through its data-seat-id; null otherwise. */
function seatFromEventTarget(event: KeyboardEvent): Seat | null {
  const source = event.target instanceof HTMLElement ? event.target : null
  const rawSeatId = source?.dataset.seatId
  if (rawSeatId === undefined) {
    return null
  }
  const seatId = Number(rawSeatId)
  return seats.value.find((seat) => seat.id === seatId) ?? null
}

function navigationKey(key: string): SeatNavigationKey | null {
  switch (key) {
    case 'ArrowLeft':
    case 'ArrowRight':
    case 'ArrowUp':
    case 'ArrowDown':
    case 'Home':
    case 'End':
      return key
    default:
      return null
  }
}

/** "Clear all" in the summary panel; announced like every other selection change (2.x). */
function onClearAll(): void {
  if (reserving.value) {
    return
  }
  clearSelection()
  announcement.value = 'Selection cleared'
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

/**
 * Places the reservation and shows the confirmation. A click while a reservation is already in flight
 * is ignored, so the busy button can never fire a second request (4.6/8.3); the button label shown in
 * the template comes from the composable and carries the busy wording meanwhile.
 */
async function onReserve(): Promise<void> {
  if (notBookableMessage.value !== '' || reserving.value) {
    return
  }
  const placed = await reserve()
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
  <section ref="mapRoot" class="seat-map">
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
      <p v-if="refreshError !== null" class="error refresh-error" role="alert">
        {{ refreshError }}
      </p>
      <button
        v-if="refreshError !== null"
        class="refresh-retry"
        type="button"
        :disabled="refreshing"
        @click="load"
      >
        Try again
      </button>
      <p v-if="notBookableMessage !== ''" class="event-not-bookable" role="alert">{{ notBookableMessage }}</p>

      <h3 class="map-heading">Choose seats</h3>

      <div class="map-header">
        <button class="refresh" type="button" :disabled="loading || refreshing" @click="load">Refresh</button>
        <p v-if="refreshing" class="refreshing" role="status">Updating seat map...</p>
      </div>

      <div v-if="created === null" class="map-layout">
        <div class="map-column">
          <ul class="legend" aria-label="Seat states">
            <li v-for="item in LEGEND" :key="item.label" class="legend-item">
              <span class="legend-symbol" :class="`legend-symbol--${item.label.toLowerCase()}`" aria-hidden="true">{{ item.symbol }}</span>
              <span class="legend-label">{{ item.label }}</span>
            </li>
          </ul>

          <p v-if="inspectedSeat !== null" class="seat-details">
            {{ inspectedSeat.sectorName }} &middot; Row {{ inspectedSeat.row }} &middot; Seat {{ inspectedSeat.number }} &middot; {{ formatPln(inspectedSeat.price) }}
          </p>

          <div v-if="showJumpControl" class="jump-control">
            <label class="jump-label" for="jump-sector">Jump to sector</label>
            <select id="jump-sector" v-model="jumpSectorId" class="jump-sector">
              <option v-for="group in layout" :key="group.sector.id" :value="group.sector.id">
                {{ group.sector.name }}
              </option>
            </select>
            <label class="jump-label" for="jump-row">Row</label>
            <select id="jump-row" v-model="jumpRow" class="jump-row">
              <option v-for="row in jumpRows" :key="row.row" :value="row.row">{{ row.row }}</option>
            </select>
            <button class="jump-go" type="button" :disabled="jumpRow === ''" @click="jumpToRow">Go</button>
          </div>

          <div v-for="group in layout" :key="group.sector.id" class="sector" :data-sector-id="group.sector.id">
            <h3 class="sector-header">
              <span class="sector-name">{{ group.sector.name }}</span>
              <span class="sector-price">{{ formatPln(group.sector.price) }}</span>
            </h3>
            <div class="seat-grid-scroll" @keydown="onGridKeydown">
              <div v-for="row in group.rows" :key="row.row" class="seat-row" :data-row="row.row">
                <span class="row-label">Row {{ row.row }}</span>
                <button
                  v-for="seat in row.seats"
                  :key="seat.id"
                  class="seat"
                  :class="[`seat--${seat.status.toLowerCase()}`, { 'seat--selected': isSelectedFree(seat) }]"
                  type="button"
                  :data-seat-id="seat.id"
                  :tabindex="seat.id === tabbableSeatId ? 0 : -1"
                  :disabled="seatDisabled(seat)"
                  :aria-pressed="isSelected(seat.id)"
                  :aria-label="seatLabel(seat)"
                  :title="seatTitle(seat)"
                  @click="onSeatClick(seat)"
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
          </div>
        </div>

        <aside class="summary" :class="{ 'summary--open': summaryOpen }">
          <button
            class="summary-toggle"
            type="button"
            :aria-expanded="summaryOpen"
            @click="summaryOpen = !summaryOpen"
          >
            {{ summaryOpen ? 'Hide selected seats' : 'Show selected seats' }}
          </button>
          <h3 class="summary-heading">Selection</h3>
          <p class="selection-count">{{ selectedSeats.length }} seat(s) selected</p>
          <p v-if="selectedSeats.length === 0" class="summary-empty">Select seats on the map</p>
          <ul v-else class="selected-seats">
            <li v-for="seat in selectedSeats" :key="seat.id" class="selected-seat">
              <span class="selected-sector">{{ seat.sectorName }}</span>
              <span class="selected-row">Row {{ seat.row }}</span>
              <span class="selected-number">Seat {{ seat.number }}</span>
              <span class="selected-price">{{ formatPln(seat.price) }}</span>
              <button
                class="remove-seat"
                type="button"
                :disabled="reserving"
                :aria-label="`Remove ${seat.sectorName}, Row ${seat.row}, Seat ${seat.number}`"
                @click="onSeatClick(seat)"
              >
                &times;
              </button>
            </li>
          </ul>
          <button v-if="selectedSeats.length > 0" class="clear-all" type="button" :disabled="reserving" @click="onClearAll">
            Clear all
          </button>
          <p class="total">Total: {{ formatPln(total) }}</p>
          <p class="selection-announcement" role="status">{{ announcement }}</p>

          <template v-if="notBookableMessage === ''">
            <div class="reserve-row">
              <button
                class="reserve"
                type="button"
                :disabled="!canReserve || reserving"
                :aria-busy="reserving ? 'true' : undefined"
                @click="onReserve"
              >
                {{ reserveButtonLabel }}
              </button>
              <p v-if="!canReserve || reserving" class="reserve-reason">{{ reserveDisabledReason }}</p>
              <p v-if="reserveError" class="error reserve-error" role="alert">{{ reserveError }}</p>
              <ul v-if="unavailableSeats.length > 0" class="unavailable-seats" role="alert">
                <li v-for="seat in unavailableSeats" :key="`u-${seat.id}`" class="unavailable-seat">
                  {{ unavailableLabel(seat) }}
                </li>
              </ul>
              <p v-if="prunedSeats.length > 0" class="lost-seats-message" role="alert">
                These selected seats are no longer available:
              </p>
              <ul v-if="prunedSeats.length > 0" class="lost-seats" role="alert">
                <li v-for="seat in prunedSeats" :key="`l-${seat.id}`" class="lost-seat">
                  {{ unavailableLabel(seat) }}
                </li>
              </ul>
            </div>
          </template>
        </aside>
      </div>

      <section v-else-if="confirmation !== null" class="confirmation">
        <h3>Reservation placed</h3>
        <BookingSummary :booking="confirmation" />
        <RouterLink class="reservation-link" :to="`/my-reservations/${confirmation.id}`">View reservation</RouterLink>
      </section>
    </template>
  </section>
</template>

<style scoped>
.seat-map {
  max-width: 900px;
  margin: 0 auto;
  overflow-x: clip;
}

.map-column {
  min-width: 0;
}

.seat-grid-scroll {
  overflow-x: auto;
  min-width: 0;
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
  display: flex;
  align-items: center;
  gap: 0.75rem;
  margin-bottom: 1rem;
}

.refreshing {
  margin: 0;
  color: #666;
  font-style: italic;
}

.refresh-retry {
  margin-bottom: 1rem;
}

.jump-control {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.5rem;
  margin-bottom: 1rem;
}

.jump-label {
  font-weight: 600;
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
  width: max-content;
  min-width: 100%;
  flex-wrap: nowrap;
}

.row-label {
  position: sticky;
  left: 0;
  z-index: 1;
  min-width: 4rem;
  padding-right: 0.5rem;
  background: #fff;
  font-weight: 600;
}

.seat {
  display: inline-flex;
  flex-direction: column;
  align-items: center;
  min-width: 3rem;
  min-height: 24px;
  padding: 0.25rem 0.5rem;
  border: 2px solid #444;
  border-radius: 4px;
  background: #fff;
  cursor: pointer;
  flex: 0 0 auto;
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

.map-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 16rem;
  gap: 1.5rem;
  align-items: start;
}

.summary {
  position: sticky;
  top: 1rem;
  max-height: calc(100vh - 2rem);
  overflow-y: auto;
  padding: 1rem;
  border: 1px solid #ddd;
  border-radius: 4px;
  background: #fff;
}

.summary-toggle {
  display: none;
}

.summary-heading {
  margin: 0 0 0.5rem;
}

.selection-count {
  margin: 0 0 0.5rem;
  font-weight: 600;
}

.summary-empty {
  margin: 0 0 0.5rem;
  color: #666;
  font-style: italic;
}

.selected-seats {
  list-style: none;
  padding: 0;
  margin: 0 0 0.5rem;
  max-height: 10rem;
  overflow-y: auto;
}

.selected-seat {
  display: flex;
  align-items: center;
  gap: 0.5rem;
}

.remove-seat {
  margin-left: auto;
  border: 1px solid #b00020;
  border-radius: 4px;
  background: #fff;
  color: #b00020;
  cursor: pointer;
  padding: 0 0.4rem;
}

.clear-all {
  margin: 0 0 0.5rem;
  border: 1px solid #444;
  border-radius: 4px;
  background: #fff;
  cursor: pointer;
  padding: 0.2rem 0.5rem;
}

.total {
  font-weight: 600;
}

.reserve-row {
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
}

.reserve-reason {
  margin: 0;
  color: #666;
  font-size: 0.85rem;
}

.unavailable-seats,
.lost-seats {
  margin: 0;
  padding-left: 1.1rem;
  color: #b00020;
  font-size: 0.85rem;
}

.lost-seats-message {
  margin: 0;
  color: #b00020;
  font-size: 0.85rem;
  font-weight: 600;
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

@media (max-width: 480px) {
  .seat-map {
    padding-bottom: 12rem;
  }

  .seat,
  .seat-row {
    scroll-margin-bottom: 6rem;
  }

  .map-layout {
    grid-template-columns: minmax(0, 1fr);
  }

  .summary {
    position: fixed;
    left: 0;
    right: 0;
    bottom: 0;
    top: auto;
    max-height: none;
    border-radius: 8px 8px 0 0;
    box-shadow: 0 -2px 8px rgba(0, 0, 0, 0.2);
    z-index: 10;
  }

  .summary-toggle {
    display: block;
    width: 100%;
    margin-bottom: 0.5rem;
  }

  .summary-heading {
    display: none;
  }

  .summary-empty,
  .selected-seats,
  .clear-all {
    display: none;
  }

  .summary--open .summary-empty {
    display: block;
  }

  .summary--open .selected-seats {
    display: block;
  }

  .summary--open .clear-all {
    display: inline-block;
  }
}
</style>
