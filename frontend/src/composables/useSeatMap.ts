import { computed, onMounted, ref } from 'vue'

import {
  ApiError,
  createBookingWithSeats,
  type Booking,
  type UnavailableSeat,
} from '../api/bookings'
import { fetchSeatMap, type Seat, type SeatSector } from '../api/seats'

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
 * seat that is no longer bookable.
 */
export function useSeatMap(eventId: number) {
  const sectors = ref<SeatSector[]>([])
  const seats = ref<Seat[]>([])
  const loading = ref(true)
  const loadError = ref<string | null>(null)

  const selectedIds = ref<number[]>([])

  /** Non-null right after a refused over-limit toggle; cleared by the next accepted toggle. */
  const limitWarning = ref<string | null>(null)

  const reserving = ref(false)
  const reserveError = ref<string | null>(null)
  const unavailableSeats = ref<UnavailableSeat[]>([])
  const created = ref<Booking | null>(null)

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
    loading.value = true
    loadError.value = null
    try {
      const map = await fetchSeatMap(eventId)
      sectors.value = map.sectors
      seats.value = map.seats
      pruneSelection()
    } catch (reason: unknown) {
      loadError.value = messageOf(reason, SEAT_MAP_UNAVAILABLE)
    } finally {
      loading.value = false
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
      return
    }
    if (selectedIds.value.length >= MAX_SEATS) {
      limitWarning.value = SEAT_LIMIT_MESSAGE
      return
    }
    selectedIds.value = [...selectedIds.value, seat.id]
    limitWarning.value = null
  }

  /** Empties the selection from the summary's "Clear all" action (2.x). */
  function clearSelection(): void {
    selectedIds.value = []
    limitWarning.value = null
  }

  function pruneSelection(): void {
    selectedIds.value = selectedIds.value.filter((id) => seatsById.value.get(id)?.status === 'FREE')
  }

  /** Places the booking; the customer name is not collected client-side anymore (N1). */
  async function reserve(): Promise<Booking | null> {
    reserveError.value = null
    unavailableSeats.value = []
    if (!canReserve.value) {
      return null
    }
    reserving.value = true
    try {
      const booking = await createBookingWithSeats(eventId, '', [...selectedIds.value])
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
    loadError,
    selectedIds,
    selectedSeats,
    total,
    canReserve,
    reserveDisabledReason,
    limitWarning,
    reserving,
    reserveError,
    unavailableSeats,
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
