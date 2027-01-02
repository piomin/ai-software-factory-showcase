import { computed, onMounted, ref } from 'vue'

import {
  ApiError,
  createBookingWithSeats,
  type Booking,
  type UnavailableSeat,
} from '../api/bookings'
import { fetchSeatMap, type Seat, type SeatSector } from '../api/seats'
import { useAuth } from './useAuth'

/** Selecting more than this many seats is refused outright (6.2/6.3, 1.4). */
export const MIN_SEATS = 1
export const MAX_SEATS = 10

/** Shown when an (MAX_SEATS+1)-th seat is clicked; the selection then stays at MAX_SEATS (1.4). */
export const SEAT_LIMIT_MESSAGE = 'You can select up to 10 seats'

/** Label of the reserve button while it is clickable (4.6). */
export const RESERVE_LABEL = 'Reserve seats'
/** Label of the reserve button while the reservation request is in flight (4.6/8.3). */
export const RESERVE_BUSY_LABEL = 'Reserving...'

/** Shown for 5xx, unparseable bodies and network failures while reading the map (N3). */
export const SEAT_MAP_UNAVAILABLE = 'The seat map is temporarily unavailable, please try again later'
/** Shown for 5xx, unparseable bodies and network failures while reserving (N3). */
export const BOOKING_UNAVAILABLE = 'Booking is temporarily unavailable, please try again later'

/**
 * Prefix of the sessionStorage keys that hold a seat selection (5.1). Only seat ids are stored
 * under `seat-selection:<eventId>` - never names or any other personal data (N5).
 */
export const SEAT_SELECTION_KEY_PREFIX = 'seat-selection:'

/** sessionStorage key the selection of one event is persisted under (5.1). */
export function seatSelectionKey(eventId: number): string {
  return `${SEAT_SELECTION_KEY_PREFIX}${eventId}`
}

/**
 * Removes every persisted seat selection, whichever event it belongs to. Called when the customer
 * signs out (5.2); a token expiry (401) deliberately does not clear them, so the selection survives
 * the re-login round-trip it was introduced for (5.1).
 */
export function clearSeatSelections(): void {
  const store = seatStore()
  if (store === null) {
    return
  }
  try {
    for (const key of Object.keys(store)) {
      if (key.startsWith(SEAT_SELECTION_KEY_PREFIX)) {
        store.removeItem(key)
      }
    }
  } catch {
    // Storage can refuse enumeration (private mode); there is nothing to clear then.
  }
}

function seatStore(): Storage | null {
  try {
    return globalThis.sessionStorage ?? null
  } catch {
    return null
  }
}

/** Accepts only whole seat numbers; anything else inside a stored entry makes it malformed. */
function isSeatId(candidate: unknown): candidate is number {
  return typeof candidate === 'number' && Number.isInteger(candidate)
}

/**
 * Owns the seat map of one event: the loaded sectors/seats, the locally selected seat ids and the
 * reserve action. Selection only ever affects FREE seats and never grows past MAX_SEATS - the
 * (MAX_SEATS+1)-th toggle is refused and {@link SEAT_LIMIT_MESSAGE} is exposed through
 * {@link limitWarning} (1.4). The running total is derived from the selected ones, and a 409 from
 * the booking call drops the conflicting seats from the selection and reloads the map (3.3/6.4).
 * Selected ids that stop being FREE after any reload are pruned so the summary can never offer a
 * seat that is no longer bookable, and named through {@link prunedSeats} so the customer learns
 * which seats were lost (4.2/4.3).
 *
 * Loads split into a first load and refreshes (4.1/4.4): while no map has been rendered yet
 * {@link loading} covers the placeholder, afterwards the already rendered sectors/seats stay on
 * screen untouched until the response arrives ({@link refreshing} covers that phase and can disable
 * the refresh control). A refresh failure keeps the last known map, reports through
 * {@link refreshError} instead of {@link loadError}, and never touches the conflict messages of a
 * failed reservation, so a failing reload after a 409 shows both.
 *
   * Every reload that drops selected seats because they stopped being FREE names them through
   * {@link prunedSeats} so the UI can report the lost seats instead of pruning silently (4.2/4.3).
   *
   * The selection is persisted per event in sessionStorage under `seat-selection:<eventId>`, ids
   * only (5.1/N5): it is restored before the first load and then validated by the normal pruning,
   * the key is rewritten on every selection change and removed after a successful reservation;
   * signing out clears every such key through {@link clearSeatSelections} (5.2), while a corrupt
   * entry is removed and ignored instead of crashing (5.1).
   */
export function useSeatMap(eventId: number) {
  /** Signed-in account, read for the client-side label of a reservation (6.5); never sent. */
  const { profile } = useAuth()
  const sectors = ref<SeatSector[]>([])
  const seats = ref<Seat[]>([])
  const loading = ref(true)
  const refreshing = ref(false)
  const loadError = ref<string | null>(null)
  const refreshError = ref<string | null>(null)

  /** True once a seat map has been rendered; from then on every load refreshes in place. */
  const mapRendered = ref(false)

  const selectedIds = ref<number[]>([])

  /** Non-null right after a refused over-limit toggle; cleared by the next accepted toggle. */
  const limitWarning = ref<string | null>(null)

  const reserving = ref(false)
  const reserveError = ref<string | null>(null)
  const unavailableSeats = ref<UnavailableSeat[]>([])
  const created = ref<Booking | null>(null)

  /**
   * Selected seats the most recent reload removed from the selection because they were no longer
   * FREE, named (sector, row, number) so the UI can report them next to the reserve button (4.2).
   * Cleared by the next load and by any accepted selection change; seats a 409 already named
   * through {@link unavailableSeats} never appear here again.
   */
  const prunedSeats = ref<Seat[]>([])

  /**
   * Id to seat index, rebuilt only when the seat list itself changes. Exposed so the screen can
   * resolve a delegated event target (or any other id lookup) in O(1) instead of walking the full
   * list on every click, hover or focus of a 2,000 seat plan (N5).
   */
  const seatsById = computed(() => new Map(seats.value.map((seat) => [seat.id, seat])))

  const storageKey = seatSelectionKey(eventId)

  /**
   * Writes the current seat ids to this event's sessionStorage key, dropping the key when the
   * selection is empty. Only ids are stored (N5); a storage that refuses writes is tolerated and
   * the in-memory selection keeps working (5.1).
   */
  function persistSelection(): void {
    const store = seatStore()
    if (store === null) {
      return
    }
    try {
      if (selectedIds.value.length === 0) {
        store.removeItem(storageKey)
      } else {
        store.setItem(storageKey, JSON.stringify([...selectedIds.value]))
      }
    } catch {
      // Storage can refuse writes (private mode); the selection still works in memory.
    }
  }

  /** Forgets the persisted selection, e.g. after the reservation consumed it (5.1). */
  function clearPersistedSelection(): void {
    try {
      seatStore()?.removeItem(storageKey)
    } catch {
      // Nothing left to forget in a store that refuses removals.
    }
  }

  /**
   * Restores the persisted ids of this event before the first map load; keys of other events are
   * never read, an unparseable or malformed entry is removed and ignored, and ids beyond
   * MAX_SEATS are dropped so a tampered entry cannot outgrow the limit. The restored selection is
   * validated by the normal {@link pruneSelection} against the fresh map (5.1/5.2).
   */
  function restoreSelection(): void {
    const store = seatStore()
    if (store === null) {
      return
    }
    let raw: string | null = null
    try {
      raw = store.getItem(storageKey)
    } catch {
      return
    }
    if (raw === null) {
      return
    }
    try {
      const parsed: unknown = JSON.parse(raw)
      if (!Array.isArray(parsed) || !parsed.every(isSeatId)) {
        throw new TypeError('not a list of seat ids')
      }
      selectedIds.value = parsed.slice(0, MAX_SEATS)
    } catch {
      try {
        store.removeItem(storageKey)
      } catch {
        // A store that refuses removals still gets the corrupt entry ignored.
      }
    }
  }

  const selectedSeats = computed(() =>
    selectedIds.value
      .map((id) => seatsById.value.get(id))
      .filter((seat): seat is Seat => seat !== undefined),
  )

  const total = computed(() => selectedSeats.value.reduce((sum, seat) => sum + seat.price, 0))

  const canReserve = computed(
    () => selectedIds.value.length >= MIN_SEATS && selectedIds.value.length <= MAX_SEATS,
  )

  /** Why the reserve button is currently disabled, rendered next to it whenever it is (2.x). */
  const reserveDisabledReason = computed(() => {
    if (reserving.value) {
      return 'Reserving seats...'
    }
    if (selectedIds.value.length < MIN_SEATS) {
      return 'Select at least one seat'
    }
    return ''
  })

  /**
   * Label of the reserve button: {@link RESERVE_BUSY_LABEL} while the reservation request is in flight
   * so the customer sees that the click registered, {@link RESERVE_LABEL} otherwise (4.6).
   */
  const reserveButtonLabel = computed(() => (reserving.value ? RESERVE_BUSY_LABEL : RESERVE_LABEL))

  async function load(): Promise<void> {
    const refresh = mapRendered.value
    if (refresh) {
      refreshing.value = true
      refreshError.value = null
    } else {
      loading.value = true
      loadError.value = null
      restoreSelection()
    }
    prunedSeats.value = []
    const previousSeats = seats.value
    try {
      const map = await fetchSeatMap(eventId)
      sectors.value = map.sectors
      seats.value = map.seats
      pruneSelection(previousSeats)
      mapRendered.value = true
    } catch (reason: unknown) {
      const message = messageOf(reason, SEAT_MAP_UNAVAILABLE)
      if (refresh) {
        refreshError.value = message
      } else {
        loadError.value = message
      }
    } finally {
      if (refresh) {
        refreshing.value = false
      } else {
        loading.value = false
      }
    }
  }

  function isSelected(seatId: number): boolean {
    return selectedIds.value.includes(seatId)
  }

  /**
   * Toggles a seat but only when it is free; held and sold seats are inert (6.3). An addition that
   * would exceed MAX_SEATS is refused and {@link SEAT_LIMIT_MESSAGE} lands in {@link limitWarning}
   * until the next accepted toggle (1.4). While a reservation is in flight every toggle is ignored so
   * the payload of the running request cannot change underneath it (4.6/8.3).
   */
  function toggleSeat(seat: Seat): void {
    if (reserving.value) {
      return
    }
    if (seat.status !== 'FREE') {
      return
    }
    if (selectedIds.value.includes(seat.id)) {
      selectedIds.value = selectedIds.value.filter((id) => id !== seat.id)
      limitWarning.value = null
      prunedSeats.value = []
      persistSelection()
      return
    }
    if (selectedIds.value.length >= MAX_SEATS) {
      limitWarning.value = SEAT_LIMIT_MESSAGE
      return
    }
    selectedIds.value = [...selectedIds.value, seat.id]
    limitWarning.value = null
    prunedSeats.value = []
    persistSelection()
  }

  /**
   * Empties the selection from the summary's "Clear all" action (2.x); ignored while a reservation
   * is in flight so the running payload stays intact (4.6/8.3).
   */
  function clearSelection(): void {
    if (reserving.value) {
      return
    }
    selectedIds.value = []
    limitWarning.value = null
    prunedSeats.value = []
    persistSelection()
  }

  /**
   * Drops every selected id that is not FREE on the freshly loaded map and names what it removed
   * in {@link prunedSeats}. Ids gone from the new map entirely are named from `previousSeats`, the
   * list as it stood before the reload, so a vanished seat is still reportable.
   */
  function pruneSelection(previousSeats: Seat[]): void {
    const dropped = selectedIds.value.filter((id) => seatsById.value.get(id)?.status !== 'FREE')
    if (dropped.length === 0) {
      return
    }
    const previousById = new Map(previousSeats.map((seat) => [seat.id, seat]))
    prunedSeats.value = dropped.flatMap((id) => {
      const seat = seatsById.value.get(id) ?? previousById.get(id)
      return seat === undefined ? [] : [seat]
    })
    selectedIds.value = selectedIds.value.filter((id) => !dropped.includes(id))
    persistSelection()
  }

  /**
   * Places the booking under the signed-in account's display name (6.5). No screen asks for a
   * customer name anymore, and the name is *not* sent either (N2): `createBookingWithSeats` keeps the
   * parameter client-side only because the owner is the identity the gateway read from the token.
   * A call made while one is already in flight is refused outright - the guard lives here as well as
   * on the button, so a repeated click reaches neither the API nor the reset of the conflict state
   * (4.6/8.3).
   */
  async function reserve(): Promise<Booking | null> {
    if (reserving.value) {
      return null
    }
    reserveError.value = null
    unavailableSeats.value = []
    prunedSeats.value = []
    if (!canReserve.value) {
      return null
    }
    reserving.value = true
    try {
      const booking = await createBookingWithSeats(eventId, profile.value?.displayName ?? '', [
        ...selectedIds.value,
      ])
      created.value = booking
      clearPersistedSelection()
      return booking
    } catch (reason: unknown) {
      if (reason instanceof ApiError && reason.status === 409) {
        reserveError.value = reason.message
        unavailableSeats.value = reason.unavailableSeats
        const gone = new Set(reason.unavailableSeats.map((seat) => seat.id))
        selectedIds.value = selectedIds.value.filter((id) => !gone.has(id))
        persistSelection()
        await load()
      } else {
        reserveError.value = messageOf(reason, BOOKING_UNAVAILABLE)
      }
      return null
    } finally {
      reserving.value = false
    }
  }

  onMounted(load)

  return {
    sectors,
    seats,
    seatsById,
    loading,
    refreshing,
    loadError,
    refreshError,
    selectedIds,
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
  }
}

function messageOf(reason: unknown, unavailable: string): string {
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return unavailable
}

/** One rendered row of a sector - the unit the keyboard grid navigation moves within (req 3.4). */
export interface SeatRowLayout {
  row: string
  seats: Seat[]
}

/** Keys the roving-tabindex grid owns; every other key stays with the browser (req 3.4). */
export type SeatNavigationKey = 'ArrowLeft' | 'ArrowRight' | 'ArrowUp' | 'ArrowDown' | 'Home' | 'End'

/**
 * Resolves the seat that should receive focus when `key` is pressed on `seat` inside the given
 * sector rows (roving tabindex, req 3.4). Horizontal moves and Home/End stay in the current row
 * and skip HELD/SOLD gaps by list position; vertical moves go to the selectable seat with the
 * closest seat number in the adjacent existing row, so missing rows are skipped as well. `null`
 * means focus must not move: grid edge, neighbor row without a selectable seat, or a seat that is
 * not part of `rows`.
 */
export function resolveSeatFocus(rows: SeatRowLayout[], seat: Seat, key: SeatNavigationKey): Seat | null {
  const rowIndex = rows.findIndex((candidate) => candidate.seats.some((s) => s.id === seat.id))
  if (rowIndex === -1) {
    return null
  }
  const rowSeats = rows[rowIndex].seats
  const seatIndex = rowSeats.findIndex((candidate) => candidate.id === seat.id)
  switch (key) {
    case 'Home':
      return rowSeats.find(isNavigableSeat) ?? null
    case 'End':
      return [...rowSeats].reverse().find(isNavigableSeat) ?? null
    case 'ArrowLeft':
      return scanRow(rowSeats, seatIndex, -1)
    case 'ArrowRight':
      return scanRow(rowSeats, seatIndex, 1)
    case 'ArrowUp':
      return closestSeatInRow(rows[rowIndex - 1], seat.number)
    case 'ArrowDown':
      return closestSeatInRow(rows[rowIndex + 1], seat.number)
  }
}

function scanRow(rowSeats: Seat[], fromIndex: number, step: number): Seat | null {
  for (let i = fromIndex + step; i >= 0 && i < rowSeats.length; i += step) {
    if (isNavigableSeat(rowSeats[i])) {
      return rowSeats[i]
    }
  }
  return null
}

function closestSeatInRow(row: SeatRowLayout | undefined, number: number): Seat | null {
  if (row === undefined) {
    return null
  }
  let closest: Seat | null = null
  for (const candidate of row.seats) {
    if (!isNavigableSeat(candidate)) {
      continue
    }
    if (closest === null || Math.abs(candidate.number - number) < Math.abs(closest.number - number)) {
      closest = candidate
    }
  }
  return closest
}

/** Only free seats take part in grid navigation; held and sold seats are gaps. */
function isNavigableSeat(seat: Seat): boolean {
  return seat.status === 'FREE'
}
