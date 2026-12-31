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

/** Shown for 5xx, unparseable bodies and network failures while reading the map (N3). */
export const SEAT_MAP_UNAVAILABLE = 'The seat map is temporarily unavailable, please try again later'
/** Shown for 5xx, unparseable bodies and network failures while reserving (N3). */
export const BOOKING_UNAVAILABLE = 'Booking is temporarily unavailable, please try again later'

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

  const seatsById = computed(() => new Map(seats.value.map((seat) => [seat.id, seat])))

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

  async function load(): Promise<void> {
    const refresh = mapRendered.value
    if (refresh) {
      refreshing.value = true
      refreshError.value = null
    } else {
      loading.value = true
      loadError.value = null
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
   * until the next accepted toggle (1.4).
   */
  function toggleSeat(seat: Seat): void {
    if (seat.status !== 'FREE') {
      return
    }
    if (selectedIds.value.includes(seat.id)) {
      selectedIds.value = selectedIds.value.filter((id) => id !== seat.id)
      limitWarning.value = null
      prunedSeats.value = []
      return
    }
    if (selectedIds.value.length >= MAX_SEATS) {
      limitWarning.value = SEAT_LIMIT_MESSAGE
      return
    }
    selectedIds.value = [...selectedIds.value, seat.id]
    limitWarning.value = null
    prunedSeats.value = []
  }

  /** Empties the selection from the summary's "Clear all" action (2.x). */
  function clearSelection(): void {
    selectedIds.value = []
    limitWarning.value = null
    prunedSeats.value = []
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
  }

  /**
   * Places the booking under the signed-in account's display name (6.5). No screen asks for a
   * customer name anymore, and the name is *not* sent either (N2): `createBookingWithSeats` keeps the
   * parameter client-side only because the owner is the identity the gateway read from the token.
   */
  async function reserve(): Promise<Booking | null> {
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
      return booking
    } catch (reason: unknown) {
      if (reason instanceof ApiError && reason.status === 409) {
        reserveError.value = reason.message
        unavailableSeats.value = reason.unavailableSeats
        const gone = new Set(reason.unavailableSeats.map((seat) => seat.id))
        selectedIds.value = selectedIds.value.filter((id) => !gone.has(id))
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
    loading,
    refreshing,
    loadError,
    refreshError,
    selectedIds,
    selectedSeats,
    total,
    canReserve,
    reserveDisabledReason,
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
