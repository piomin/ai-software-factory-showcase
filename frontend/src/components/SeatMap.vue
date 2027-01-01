<script setup lang="ts">
/**
 * Seat map screen (req 3.2/3.3, 6.1-6.4): the stage sits on top, then one block per sector with its
 * name and price and its seats in regular rows. A seat is a compact 24x24 px button carrying **no
 * text**: its state is a distinct symbol *and* a distinct shape *and* colour (3.2), and a legend above
 * the plan repeats the very classes and symbols the seats use, so the key can never drift from the
 * map (1.3). Screen readers get the full description - sector, row, number, state, price - from the
 * button's accessible name instead of from visible text.
 *
 * The whole grid is driven by one set of delegated handlers on `.seat-sectors` (click, keydown,
 * mouseover/mouseleave, focusin/focusout) and every seat button is wrapped in a `v-memo` keyed on the
 * seat object, its selection, its disabled state and whether it holds the roving focus: on a 2,000
 * seat plan choosing a seat re-renders that seat only, and no seat owns a watcher or a listener of its
 * own (6.1). Event targets are resolved through an id index instead of a list walk, and each sector
 * group carries `content-visibility: auto` so off-screen sectors skip rendering work entirely (N5).
 * Free seats toggle the selection, held and sold seats are rendered disabled (6.3); a 409
 * from the booking shows the server message plus the conflicting seats inside a danger {@link Alert}
 * next to the refreshed map and reloads it (3.3/6.4).
 *
 * The selection is rendered by {@link BookingSummary} in selection mode - so seats, per-seat prices and
 * the total appear once, in one place: a sticky side panel on desktop, a bottom bar on phones whose seat
 * list folds away until the customer opens it (6.3). Whenever the reserve button is disabled the reason is rendered next to it (1.4,
 * 2.1-2.7), clicking an 11th seat is refused by the composable and the limit message reaches the polite
 * live region (1.4). A reload that pruned selected seats names them through {@link prunedSeats}, a 409
 * through {@link unavailableSeats}; both also reach the live region with the new total (N3).
 * Refreshing never replaces the rendered grid: the placeholder shows only for the first load, while
 * later loads keep the current seats, the scroll position, the focus and the selection on screen, and a
 * failing refresh keeps the last known map with a "Try again" beside the still-visible message
 * (4.1/4.4). Once the reservation is placed the customer is sent straight to the payment screen with a
 * replace, so Back from payment returns to the page before the map (6.3).
 *
 * Hovering or focusing a free seat exposes row, number and price (N2), and a polite live region
 * announces every selection change (N3). The grid collapses into a single tab stop with a roving
 * tabindex: Tab lands on exactly one seat and never has to cross every seat on the way to the summary;
 * arrow keys move the focus between free seats (gaps skipped), Home/End go to the first/last free seat
 * of the row and Enter/Space toggle the seat in focus (req 3.4).
 * While the reservation request is in flight the button says "Reserving..." instead of "Reserve
 * seats" and is marked busy, and the whole screen is locked for editing: a repeated click reaches
 * neither the API nor the composable, and seat clicks, the per-seat remove controls and "Clear all"
 * are ignored so the payload cannot change under the request (4.6/8.3).
 * On large plans (more than 20 rows across all sectors) a jump control above the map offers a sector
 * and a row select plus a "Go" action that scrolls the sector's own scroll container to the row and
 * moves the roving focus to its first seat; smaller plans never show it (req 3.3).
 *
 * On phones the seat grid scrolls inside its own container (`.seat-grid-scroll`, overflow-x: auto) so
 * the page itself never scrolls sideways from 360 to 1920 px; the row labels stay pinned to the left
 * while the grid scrolls and every seat is a 24x24 px touch target (2.6, 3.1, 3.2, N4). The map area
 * reserves bottom space and seats carry a scroll-margin so the fixed bottom summary bar never hides the
 * last row, a focused seat or a message.
 *
 * A header names the event the map belongs to - name, date and venue read from the event API - with a
 * link back to the event list (1.5). The "Choose seats" heading is paired with a link to the quantity
 * flow ("Book without choosing seats", /book/:eventId, #319), the two booking modes naming each other.
 * When the loaded event is not bookable (FINISHED, CANCELLED, DRAFT
 * or sold out) a clear message replaces the reserve action and every seat button is disabled, so the
 * customer learns about a finished event before trying to reserve (1.6). An event that fails to load
 * only degrades the header: the map stays usable and the header offers a retry.
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { resolveSeatFocus, useSeatMap, type SeatNavigationKey } from '../composables/useSeatMap'
import { ApiError, fetchEvent, type Event } from '../api/events'
import { formatPln } from '../utils/formatPrice'
import { formatEventDate } from '../utils/format'
import Alert from './ui/Alert.vue'
import BookingSummary from './BookingSummary.vue'
import type { Seat, SeatStatus } from '../api/seats'

/**
 * A DOM event. The module's `Event` import is the event *dto* of `api/events`, so the DOM type has to
 * be reached through `globalThis` wherever a handler needs the generic one.
 */
type DomEvent = globalThis.Event

/** Shown for 5xx, unparseable bodies and network failures while reading the event (N3). */
const EVENT_UNAVAILABLE = 'Event details are temporarily unavailable, please try again later'

const route = useRoute()
const router = useRouter()
const eventId = Number(route.params.eventId)

const {
  sectors,
  seats,
  seatsById,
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
  load,
  toggleSeat,
  clearSelection,
  reserve,
} = useSeatMap(eventId)

/** Whether the seat list is expanded inside the fixed bottom bar on phones (<=480px). */
const summaryOpen = ref(false)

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

/** Symbol per state, chosen so no two share a glyph; pairs with a distinct shape per state. */
const STATUS_SYMBOL: Record<SeatStatus, string> = {
  FREE: '\u25CB',
  HELD: '\u25D0',
  SOLD: '\u25CF',
}

/** Marker of a locally selected free seat; differs from every status symbol, not only in colour. */
const SELECTED_SYMBOL = '\u2713'

const SELECTED_LABEL = 'Selected'

/**
 * The four states shown in the legend (1.3). Every entry names the key class of that state, which each
 * state's color rule is written for *together with* the seat class - one declaration per state, so a key
 * chip and its seats can never drift apart while the seat queries of the map stay unambiguous.
 */
const LEGEND: ReadonlyArray<{ keyClass: string; symbol: string; label: string }> = [
  { keyClass: 'legend-symbol--free', symbol: STATUS_SYMBOL.FREE, label: STATUS_LABEL.FREE },
  { keyClass: 'legend-symbol--selected', symbol: SELECTED_SYMBOL, label: SELECTED_LABEL },
  { keyClass: 'legend-symbol--held', symbol: STATUS_SYMBOL.HELD, label: STATUS_LABEL.HELD },
  { keyClass: 'legend-symbol--sold', symbol: STATUS_SYMBOL.SOLD, label: STATUS_LABEL.SOLD },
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

/**
 * Membership test for the map. The selection holds at most ten ids, so a `Set` built once per change
 * keeps the check O(1) for every one of the up to 2,000 seats (6.1).
 */
const selectedSeatIds = computed(() => new Set(selectedSeats.value.map((seat) => seat.id)))

function isSelectedSeat(seatId: number): boolean {
  return selectedSeatIds.value.has(seatId)
}

function seatSymbol(seat: Seat): string {
  return seat.status === 'FREE' && isSelectedSeat(seat.id) ? SELECTED_SYMBOL : STATUS_SYMBOL[seat.status]
}

/** Spoken status of a seat; never rendered as text inside the seat itself (6.1). */
function seatStatusText(seat: Seat): string {
  return seat.status === 'FREE' && isSelectedSeat(seat.id) ? SELECTED_LABEL : STATUS_LABEL[seat.status]
}

/** Hover/focus tooltip of a selectable seat; disabled seats get none. */
function seatTitle(seat: Seat): string | undefined {
  if (seat.status !== 'FREE') {
    return undefined
  }
  return `Row ${seat.row}, Seat ${seat.number}, ${formatPln(seat.price)}`
}

/** The selection shown by {@link BookingSummary}: the chosen seats in the booking's own shape. */
const selectionSummary = computed(() => ({
  seats: selectedSeats.value.map((seat) => ({
    seatId: seat.id,
    sectorName: seat.sectorName,
    row: seat.row,
    number: seat.number,
    price: seat.price,
  })),
  total: total.value,
}))

/** Whether anything has to be reported about seats the customer could not keep (4.2/4.3). */
const hasConflicts = computed(
  () => reserveError.value !== null || unavailableSeats.value.length > 0 || prunedSeats.value.length > 0,
)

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
  const wasSelected = isSelectedSeat(seat.id)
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
 * The seat an event came from, read from the closest `[data-seat-id]` ancestor so one delegated
 * handler serves every seat of the plan - the inner symbol span included (6.1). The seat is looked
 * up in the id index instead of walking the seat list, so even the per-mousemove hover of a
 * 2,000 seat plan stays O(1) (N5).
 */
function seatFromEvent(event: DomEvent): Seat | null {
  const source = event.target instanceof Element ? event.target : null
  const rawSeatId = source?.closest('[data-seat-id]')?.getAttribute('data-seat-id')
  if (rawSeatId === null || rawSeatId === undefined) {
    return null
  }
  return seatsById.value.get(Number(rawSeatId)) ?? null
}

/** The one click handler of the plan: it toggles whichever seat the click landed on. */
function onGridClick(event: MouseEvent): void {
  const seat = seatFromEvent(event)
  if (seat !== null) {
    onSeatClick(seat)
  }
}

/** The one hover handler of the plan; the pointer leaving the plan clears the read-out. */
function onGridHover(event: MouseEvent): void {
  const seat = seatFromEvent(event)
  if (seat !== null) {
    inspectSeat(seat)
  }
}

/** The one focus handler of the plan; it doubles as the keyboard read-out of the seat in focus. */
function onGridFocusIn(event: FocusEvent): void {
  const seat = seatFromEvent(event)
  if (seat !== null) {
    inspectSeat(seat)
  }
}

/**
 * The one keydown handler of the seat grid (req 3.4): Enter/Space toggle the seat they were
 * pressed on, the arrow keys and Home/End move the roving focus to the seat
 * {@link resolveSeatFocus} picks. Keys the grid does not own are left to the browser.
 */
async function onGridKeydown(event: KeyboardEvent): Promise<void> {
  const seat = seatFromEvent(event)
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

/** Removes one seat through its summary line; a selected seat is always still free (6.3). */
function onRemoveSeat(seatId: number): void {
  const seat = selectedSeats.value.find((candidate) => candidate.id === seatId)
  if (seat !== undefined) {
    onSeatClick(seat)
  }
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
 * Places the reservation and, on success, sends the customer straight to the payment screen with
 * `router.replace` so Back from payment returns to the page before the map and the request is never
 * re-submitted (6.1/6.3). A click while a reservation is already in flight is ignored, so the busy
 * button can never fire a second request (4.6/8.3); the button label comes from the composable and
 * carries the busy wording meanwhile.
 */
async function onReserve(): Promise<void> {
  if (notBookableMessage.value !== '' || reserving.value) {
    return
  }
  const placed = await reserve()
  if (placed === null) {
    return
  }
  await router.replace({ name: 'booking-details', params: { id: placed.id } })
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
      <p class="mode-switch">
        No preference for seats?
        <RouterLink class="book-without-seats-link" :to="`/book/${eventId}`">Book without choosing seats</RouterLink>
      </p>

      <div class="map-header">
        <button class="refresh" type="button" :disabled="loading || refreshing" @click="load">Refresh</button>
        <p v-if="refreshing" class="refreshing" role="status">Updating seat map...</p>
      </div>

      <div class="map-layout">
        <div class="map-column">
          <ul class="legend" aria-label="Seat states">
            <li v-for="item in LEGEND" :key="item.label" class="legend-item">
              <span class="legend-symbol" :class="item.keyClass" aria-hidden="true">{{ item.symbol }}</span>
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

          <p class="stage"><span class="stage-label">Stage</span></p>

          <div
            class="seat-sectors"
            @click="onGridClick"
            @keydown="onGridKeydown"
            @mouseover="onGridHover"
            @mouseleave="clearInspectedSeat"
            @focusin="onGridFocusIn"
            @focusout="clearInspectedSeat"
          >
            <div v-for="group in layout" :key="group.sector.id" class="sector" :data-sector-id="group.sector.id">
              <h3 class="sector-header">
                <span class="sector-name">{{ group.sector.name }}</span>
                <span class="sector-price tabular-figures">{{ formatPln(group.sector.price) }}</span>
              </h3>
              <div class="seat-grid-scroll">
                <div v-for="row in group.rows" :key="row.row" class="seat-row" :data-row="row.row">
                  <span class="row-label">Row {{ row.row }}</span>
                  <button
                    v-for="seat in row.seats"
                    v-memo="[seat, seat.id === tabbableSeatId, seatDisabled(seat), isSelectedSeat(seat.id)]"
                    :key="seat.id"
                    class="seat"
                    :class="[`seat--${seat.status.toLowerCase()}`, { 'seat--selected': isSelectedSeat(seat.id) && seat.status === 'FREE' }]"
                    type="button"
                    :data-seat-id="seat.id"
                    :tabindex="seat.id === tabbableSeatId ? 0 : -1"
                    :disabled="seatDisabled(seat)"
                    :aria-pressed="isSelectedSeat(seat.id)"
                    :aria-label="seatLabel(seat)"
                    :title="seatTitle(seat)"
                  >
                    <span class="seat-symbol" aria-hidden="true">{{ seatSymbol(seat) }}</span>
                  </button>
                </div>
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
          <BookingSummary :selection="selectionSummary" :expanded="summaryOpen">
            <template #seat-actions="{ seat }">
              <button
                class="remove-seat"
                type="button"
                :disabled="reserving"
                :aria-label="`Remove ${seat.sectorName}, Row ${seat.row}, Seat ${seat.number}`"
                @click="onRemoveSeat(seat.seatId)"
              >
                &times;
              </button>
            </template>

            <template #below-seats>
              <button
                v-if="selectedSeats.length > 0"
                class="clear-all"
                type="button"
                :disabled="reserving"
                @click="onClearAll"
              >
                Clear all
              </button>
            </template>

            <template #actions>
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
                </div>
                <Alert v-if="hasConflicts" class="reserve-conflict" variant="danger">
                  <p v-if="reserveError" class="reserve-error">{{ reserveError }}</p>
                  <ul v-if="unavailableSeats.length > 0" class="unavailable-seats">
                    <li v-for="seat in unavailableSeats" :key="`u-${seat.id}`" class="unavailable-seat">
                      {{ unavailableLabel(seat) }}
                    </li>
                  </ul>
                  <p v-if="prunedSeats.length > 0" class="lost-seats-message">
                    These selected seats are no longer available:
                  </p>
                  <ul v-if="prunedSeats.length > 0" class="lost-seats">
                    <li v-for="seat in prunedSeats" :key="`l-${seat.id}`" class="lost-seat">
                      {{ unavailableLabel(seat) }}
                    </li>
                  </ul>
                </Alert>
              </template>
            </template>
          </BookingSummary>
        </aside>
      </div>
    </template>
  </section>
</template>

<style scoped>
/* One place defines the seat size: a 24x24 px touch target, shared by the legend chips (3.2, N4). */
.seat-map {
  --seat-size: 24px;
  overflow-x: clip;
}

.map-column {
  min-width: 0;
}

.seat-grid-scroll {
  min-width: 0;
  overflow-x: auto;
}

.event-header {
  display: flex;
  flex-direction: column;
  gap: var(--space-2xs);
  margin-bottom: var(--space-l);
}

.event-meta {
  color: var(--color-text-muted);
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-s);
  margin: 0;
}

.event-name {
  margin: 0;
}

.event-loading,
.loading,
.refreshing {
  color: var(--color-text-muted);
  font-style: italic;
  margin: 0;
}

.event-not-bookable {
  color: var(--color-danger);
  font-weight: 600;
}

.map-header {
  align-items: center;
  display: flex;
  gap: var(--space-s);
  margin-bottom: var(--space-m);
}

/* #319: entry to the other booking flow, quiet under the "Choose seats" heading. */
.mode-switch {
  color: var(--color-text-muted);
  margin: 0 0 var(--space-m);
}

.refresh-retry {
  margin-bottom: var(--space-m);
}

.jump-control {
  align-items: center;
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-xs);
  margin-bottom: var(--space-m);
}

.jump-label {
  font-weight: 600;
}

/* The stage: a bar across the top of the plan, so the orientation of the rows reads at a glance. */
.stage {
  background-color: var(--color-surface-raised);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-s);
  color: var(--color-text-muted);
  margin: 0 0 var(--space-m);
  padding: var(--space-2xs) var(--space-m);
  text-align: center;
}

.stage-label {
  font-family: var(--font-heading);
  font-weight: 600;
  letter-spacing: 0.35em;
  text-transform: uppercase;
}

/*
 * Rendering containment for the sector groups (N5): a sector far off-screen is skipped - its
 * layout, paint and style work is contained while it is out of view and its last real height
 * (`auto`, with 40rem as the pre-support fallback) keeps the scrollbar steady - so scrolling and
 * selecting on a 2,000 seat plan never touches the painted parts of the page. Only the browser's
 * render step is skipped: the DOM and the seat buttons are untouched, the 24x24 px targets (6.4)
 * and the shape/symbol status encoding (6.2) are exactly as before.
 */
.sector {
  contain-intrinsic-size: 40rem;
  contain-intrinsic-size: auto 40rem;
  content-visibility: auto;
  margin-bottom: var(--space-l);
}

.sector-header {
  align-items: baseline;
  display: flex;
  justify-content: space-between;
  gap: var(--space-m);
  margin-bottom: var(--space-xs);
}

.sector-price {
  color: var(--color-accent);
}

.seat-row {
  align-items: center;
  display: flex;
  flex-wrap: nowrap;
  gap: var(--space-3xs);
  margin-bottom: var(--space-3xs);
  min-width: 100%;
  width: max-content;
}

.row-label {
  background-color: var(--color-background);
  font-weight: 600;
  left: 0;
  min-width: var(--space-3xl);
  padding-right: var(--space-xs);
  position: sticky;
  z-index: 1;
}

/* A seat is a symbol only: no number, no status text (6.1). State is symbol + shape + colour. */
.seat {
  align-items: center;
  background-color: var(--color-surface);
  border: 2px solid var(--color-border-control);
  border-radius: var(--radius-xs);
  color: var(--color-text-muted);
  cursor: pointer;
  flex: 0 0 auto;
  height: var(--seat-size);
  justify-content: center;
  min-height: var(--seat-size);
  min-width: var(--seat-size);
  padding: 0;
  transition:
    background-color var(--motion-fast) var(--easing-standard),
    border-color var(--motion-fast) var(--easing-standard);
  width: var(--seat-size);
}

.seat:disabled {
  cursor: not-allowed;
}

.seat-symbol {
  font-size: 0.8125rem;
  line-height: 1;
}

/* One rule per state, written for the seat and for its legend chip together (1.3): free is an
   outlined square, held a dashed square, sold a filled circle, selected a filled accent circle. */
.seat--free,
.legend-symbol--free {
  border-color: var(--color-success);
  color: var(--color-success);
}

.seat--held,
.legend-symbol--held {
  border-color: var(--color-border-control);
  border-style: dashed;
  color: var(--color-text-muted);
}

.seat--sold,
.legend-symbol--sold {
  background-color: var(--color-surface-raised);
  border-color: var(--color-surface-raised);
  border-radius: var(--radius-full);
  color: var(--color-text-muted);
}

.seat--free:not(:disabled):hover,
.seat--free:not(:disabled):focus-visible {
  background-color: var(--color-surface-raised);
  border-color: var(--color-accent);
  outline: 2px solid var(--color-accent);
  outline-offset: 1px;
}

/* Defined after the status classes so the selected seat clearly overrides the free look (1.1/1.2). */
.seat--selected,
.legend-symbol--selected {
  background-color: var(--color-accent);
  border-color: var(--color-accent);
  border-radius: var(--radius-full);
  color: var(--color-background);
}

/*
 * Selection feedback (issue #313, 12.1 of #260): the seat pops once when it turns selected, so the
 * click that added it is visible on the map and not only in the summary beside it. `--motion-fast`
 * (120 ms) is a tick, not a wait: the animation is cosmetic, the button keeps taking the next click
 * while it runs (nothing here sets `pointer-events`, a delay or a disabled state - 12.2) and
 * deselecting is instant, because only the selected look animates in.
 */
.seat--selected {
  animation: seat-selected var(--motion-fast) var(--easing-standard);
}

@keyframes seat-selected {
  from {
    transform: scale(0.7);
  }

  60% {
    transform: scale(1.2);
  }
}

/* Reduced motion (12.3): the seat is selected, full size, on the same frame it was clicked. */
@media (prefers-reduced-motion: reduce) {
  .seat--selected {
    animation: none;
  }
}

.legend {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-s);
  list-style: none;
  margin: 0 0 var(--space-xs);
  padding: 0;
}

.legend-item {
  align-items: center;
  display: inline-flex;
  gap: var(--space-2xs);
}

/* Key chips: same states as the seats, own size, no text. */
.legend-symbol {
  align-items: center;
  border: 2px solid var(--color-border-control);
  border-radius: var(--radius-xs);
  display: inline-flex;
  height: var(--seat-size);
  justify-content: center;
  width: var(--seat-size);
}

.seat-details {
  font-weight: 600;
  margin: 0 0 var(--space-m);
  min-height: 1.25rem;
}

.map-layout {
  align-items: start;
  display: grid;
  gap: var(--space-l);
  grid-template-columns: minmax(0, 1fr) 20rem;
}

.summary {
  background-color: var(--color-surface);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-m);
  max-height: calc(100vh - 2 * var(--space-m));
  overflow-y: auto;
  padding: var(--space-m);
  position: sticky;
  top: var(--space-m);
}

.summary-toggle {
  display: none;
}

.summary-heading {
  margin: 0 0 var(--space-xs);
}

.remove-seat {
  background-color: var(--color-surface);
  border: 1px solid var(--color-danger);
  border-radius: var(--radius-xs);
  color: var(--color-danger);
  cursor: pointer;
  padding: 0 var(--space-2xs);
}

.clear-all {
  background-color: var(--color-surface);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-xs);
  cursor: pointer;
  padding: var(--space-3xs) var(--space-xs);
}

.reserve-row {
  display: flex;
  flex-direction: column;
  gap: var(--space-2xs);
}

.reserve-reason {
  color: var(--color-text-muted);
  font-size: 0.85rem;
  margin: 0;
}

/* Seats lost to a 409 or to a reload, inside the danger Alert next to the refreshed map (4.2/4.3). */
.reserve-conflict {
  margin-top: var(--space-xs);
}

.reserve-error {
  font-weight: 600;
  margin: 0;
}

.unavailable-seats,
.lost-seats {
  color: var(--color-danger);
  font-size: 0.85rem;
  margin: 0;
  padding-left: var(--space-m);
}

.lost-seats-message {
  color: var(--color-danger);
  font-size: 0.85rem;
  font-weight: 600;
  margin: 0;
}

.error {
  color: var(--color-danger);
}

/* Phone: the plan keeps its own horizontal scroll and the summary becomes a bottom bar (2.6, 6.3). */
@media (max-width: 30rem) {
  .seat-map {
    padding-bottom: calc(var(--space-3xl) * 3);
  }

  .seat,
  .seat-row {
    scroll-margin-bottom: calc(var(--space-3xl) * 1.5);
  }

  .map-layout {
    grid-template-columns: minmax(0, 1fr);
  }

  .summary {
    border-radius: var(--radius-m) var(--radius-m) 0 0;
    bottom: 0;
    box-shadow: var(--shadow-lg);
    left: 0;
    max-height: none;
    position: fixed;
    right: 0;
    top: auto;
    z-index: 10;
  }

  .summary-toggle {
    display: block;
    margin-bottom: var(--space-xs);
    width: 100%;
  }

  .summary-heading {
    display: none;
  }
}
</style>
