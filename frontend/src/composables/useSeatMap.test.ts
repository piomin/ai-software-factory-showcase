import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'

import { ApiError, createBookingWithSeats, type Booking } from '../api/bookings'
import { fetchSeatMap } from '../api/seats'
import type { Seat, SeatMap as SeatMapDto } from '../api/seats'
import { setProfile } from './useAuth'
import {
  BOOKING_UNAVAILABLE,
  MAX_SEATS,
  RESERVE_BUSY_LABEL,
  RESERVE_LABEL,
  SEAT_LIMIT_MESSAGE,
  SEAT_MAP_UNAVAILABLE,
  resolveSeatFocus,
  useSeatMap,
  type SeatRowLayout,
} from './useSeatMap'

vi.mock('../api/seats', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api/seats')>()),
  fetchSeatMap: vi.fn(),
}))
vi.mock('../api/bookings', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api/bookings')>()),
  createBookingWithSeats: vi.fn(),
}))

function freeSeat(id: number): Seat {
  return { id, sectorId: 1, sectorName: 'Standard', row: 'A', number: id, status: 'FREE', price: 50 }
}

function seatMapDto(count: number): SeatMapDto {
  return {
    eventId: 7,
    sectors: [{ id: 1, name: 'Standard', price: 50 }],
    seats: Array.from({ length: count }, (_, i) => freeSeat(101 + i)),
  }
}

function withSetup(): ReturnType<typeof useSeatMap> {
  let result!: ReturnType<typeof useSeatMap>
  mount(
    defineComponent({
      setup() {
        result = useSeatMap(7)
        return () => null
      },
    }),
  )
  return result
}

async function setupWithSeatMap(count: number) {
  vi.mocked(fetchSeatMap).mockResolvedValue(seatMapDto(count))
  const result = withSetup()
  await flushPromises()
  return result
}

describe('useSeatMap', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    sessionStorage.clear()
    setProfile(null)
  })

  it('refuses to add an eleventh seat and exposes the exact limit message', async () => {
    const map = await setupWithSeatMap(12)
    const seats = map.seats.value

    for (let i = 0; i < MAX_SEATS; i += 1) {
      map.toggleSeat(seats[i])
    }
    expect(map.selectedIds.value).toHaveLength(MAX_SEATS)
    expect(map.limitWarning.value).toBeNull()

    map.toggleSeat(seats[MAX_SEATS])

    expect(map.selectedIds.value).toHaveLength(MAX_SEATS)
    expect(map.limitWarning.value).toBe('You can select up to 10 seats')
    expect(map.limitWarning.value).toBe(SEAT_LIMIT_MESSAGE)
    expect(map.canReserve.value).toBe(true)
  })

  it('clears the limit warning once a seat is removed and accepts a new one in its place', async () => {
    const map = await setupWithSeatMap(12)
    const seats = map.seats.value

    for (let i = 0; i < MAX_SEATS; i += 1) {
      map.toggleSeat(seats[i])
    }
    map.toggleSeat(seats[MAX_SEATS])
    expect(map.limitWarning.value).toBe(SEAT_LIMIT_MESSAGE)

    map.toggleSeat(seats[0])
    expect(map.selectedIds.value).toHaveLength(MAX_SEATS - 1)
    expect(map.limitWarning.value).toBeNull()

    map.toggleSeat(seats[MAX_SEATS])
    expect(map.selectedIds.value).toHaveLength(MAX_SEATS)
    expect(map.limitWarning.value).toBeNull()
  })

  it('clearSelection empties the selection and names it as the reserve reason', async () => {
    const map = await setupWithSeatMap(3)

    map.toggleSeat(map.seats.value[0])
    map.toggleSeat(map.seats.value[1])
    expect(map.selectedSeats.value).toHaveLength(2)

    map.clearSelection()

    expect(map.selectedSeats.value).toHaveLength(0)
    expect(map.total.value).toBe(0)
    expect(map.canReserve.value).toBe(false)
    expect(map.reserveDisabledReason.value).toBe('Select at least one seat')
  })

  it('exposes the id index the screen resolves event targets through, and it ignores unknown ids', async () => {
    const map = await setupWithSeatMap(3)

    expect(map.seatsById.value.size).toBe(3)
    expect(map.seatsById.value.get(101)).toBe(map.seats.value[0])
    expect(map.seatsById.value.get(999)).toBeUndefined()
  })

  it('names the reservation after the signed-in account, keeping the API signature', async () => {
    const map = await setupWithSeatMap(3)
    setProfile({ email: 'ada@example.com', displayName: 'Ada Lovelace' })
    vi.mocked(createBookingWithSeats).mockResolvedValue({ id: 42 } as Awaited<
      ReturnType<typeof createBookingWithSeats>
    >)

    map.toggleSeat(map.seats.value[0])
    await map.reserve()

    expect(createBookingWithSeats).toHaveBeenCalledWith(7, 'Ada Lovelace', [101])
  })

  it('reserves with an empty name while no profile is loaded, still keeping the API signature', async () => {
    const map = await setupWithSeatMap(3)
    vi.mocked(createBookingWithSeats).mockResolvedValue({ id: 42 } as Awaited<
      ReturnType<typeof createBookingWithSeats>
    >)

    map.toggleSeat(map.seats.value[0])
    await map.reserve()

    expect(createBookingWithSeats).toHaveBeenCalledWith(7, '', [101])
  })

  it('refreshes in place: a second load never shows the first-load state and keeps seats and selection', async () => {
    const map = await setupWithSeatMap(3)
    map.toggleSeat(map.seats.value[0])

    let settleRefresh!: (map: SeatMapDto) => void
    const pending = new Promise<SeatMapDto>((resolve) => {
      settleRefresh = resolve
    })
    vi.mocked(fetchSeatMap).mockReturnValue(pending)

    const refresh = map.load()
    await nextTick()

    expect(map.loading.value).toBe(false)
    expect(map.refreshing.value).toBe(true)
    expect(map.seats.value).toHaveLength(3)
    expect(map.selectedIds.value).toEqual([101])

    settleRefresh(seatMapDto(3))
    await refresh

    expect(map.refreshing.value).toBe(false)
    expect(map.seats.value).toHaveLength(3)
    expect(map.selectedIds.value).toEqual([101])
    expect(map.total.value).toBe(50)
    expect(map.loadError.value).toBeNull()
    expect(map.refreshError.value).toBeNull()
  })

  it('keeps the last known map when a refresh fails and reports it through refreshError only', async () => {
    const map = await setupWithSeatMap(3)

    vi.mocked(fetchSeatMap).mockRejectedValue(new Error('network down'))
    await map.load()

    expect(map.seats.value).toHaveLength(3)
    expect(map.refreshError.value).toBe(SEAT_MAP_UNAVAILABLE)
    expect(map.loadError.value).toBeNull()
    expect(map.refreshing.value).toBe(false)

    vi.mocked(fetchSeatMap).mockResolvedValue(seatMapDto(4))
    await map.load()

    expect(map.seats.value).toHaveLength(4)
    expect(map.refreshError.value).toBeNull()
  })

  it('after a failed reload following a 409 keeps the conflict message next to the refresh error', async () => {
    const map = await setupWithSeatMap(3)
    map.toggleSeat(map.seats.value[0])
    map.toggleSeat(map.seats.value[1])
    vi.mocked(createBookingWithSeats).mockRejectedValue(
      new ApiError(
        'Some of the selected seats are no longer available',
        'Conflict',
        'Some of the selected seats are no longer available',
        409,
        [{ id: 101, sectorName: 'Standard', row: 'A', number: 101, status: 'SOLD' }],
      ),
    )
    vi.mocked(fetchSeatMap).mockRejectedValue(new Error('network down'))

    await map.reserve()

    expect(map.seats.value).toHaveLength(3)
    expect(map.reserveError.value).toBe('Some of the selected seats are no longer available')
    expect(map.refreshError.value).toBe(SEAT_MAP_UNAVAILABLE)
    expect(map.loadError.value).toBeNull()
    expect(map.selectedIds.value).toEqual([102])
    expect(sessionStorage.getItem('seat-selection:7')).toBe('[102]')
    expect(map.prunedSeats.value).toHaveLength(0)
  })

  it('names the selected seats a reload turned unavailable through prunedSeats and clears the report on the next load or toggle', async () => {
    const map = await setupWithSeatMap(3)
    map.toggleSeat(map.seats.value[0])
    map.toggleSeat(map.seats.value[1])

    const pruned = seatMapDto(3)
    pruned.seats[1] = { ...pruned.seats[1], status: 'SOLD' }
    vi.mocked(fetchSeatMap).mockResolvedValue(pruned)
    await map.load()

    expect(map.selectedIds.value).toEqual([101])
    expect(map.prunedSeats.value).toHaveLength(1)
    expect(map.prunedSeats.value[0]?.id).toBe(102)
    expect(map.prunedSeats.value[0]).toMatchObject({ sectorName: 'Standard', row: 'A', number: 102 })
    expect(map.total.value).toBe(50)

    vi.mocked(fetchSeatMap).mockResolvedValue(seatMapDto(3))
    await map.load()
    expect(map.prunedSeats.value).toHaveLength(0)

    map.toggleSeat(map.seats.value[1])
    expect(map.selectedIds.value).toEqual([101, 102])
    vi.mocked(fetchSeatMap).mockResolvedValue(pruned)
    await map.load()
    expect(map.prunedSeats.value).toHaveLength(1)

    map.toggleSeat(map.seats.value[2])
    expect(map.prunedSeats.value).toHaveLength(0)
  })

  it('names a selected seat that vanished from the reloaded map using the seat list before the reload', async () => {
    const map = await setupWithSeatMap(3)
    map.toggleSeat(map.seats.value[0])
    map.toggleSeat(map.seats.value[1])

    vi.mocked(fetchSeatMap).mockResolvedValue({
      eventId: 7,
      sectors: [{ id: 1, name: 'Standard', price: 50 }],
      seats: [freeSeat(101), freeSeat(103)],
    })
    await map.load()

    expect(map.selectedIds.value).toEqual([101])
    expect(map.prunedSeats.value).toHaveLength(1)
    expect(map.prunedSeats.value[0]?.id).toBe(102)
    expect(map.prunedSeats.value[0]?.row).toBe('A')
  })

  it('keeps the whole selection and reports nothing pruned when reserving fails with a 5xx', async () => {
    const map = await setupWithSeatMap(3)
    map.toggleSeat(map.seats.value[0])
    map.toggleSeat(map.seats.value[1])
    vi.mocked(createBookingWithSeats).mockRejectedValue(new Error('booking-service is down'))

    await map.reserve()

    expect(map.reserveError.value).toBe(BOOKING_UNAVAILABLE)
    expect(map.selectedIds.value).toEqual([101, 102])
    expect(map.prunedSeats.value).toHaveLength(0)
    expect(fetchSeatMap).toHaveBeenCalledTimes(1)
  })

  it('ignores toggles and clear-all and refuses a second reserve while a reservation is in flight, then restores them', async () => {
    const map = await setupWithSeatMap(3)
    map.toggleSeat(map.seats.value[0])
    map.toggleSeat(map.seats.value[1])

    let settleBooking!: (booking: Booking) => void
    const pending = new Promise<Booking>((resolve) => {
      settleBooking = resolve
    })
    vi.mocked(createBookingWithSeats).mockReturnValue(pending)

    const first = map.reserve()
    await nextTick()

    expect(map.reserving.value).toBe(true)
    expect(createBookingWithSeats).toHaveBeenCalledTimes(1)

    await map.reserve()
    expect(createBookingWithSeats).toHaveBeenCalledTimes(1)

    map.toggleSeat(map.seats.value[2])
    map.clearSelection()
    expect(map.selectedIds.value).toEqual([101, 102])

    settleBooking({ id: 42 } as Booking)
    await first
    await flushPromises()

    expect(map.reserving.value).toBe(false)
    expect(map.created.value?.id).toBe(42)

    map.toggleSeat(map.seats.value[2])
    expect(map.selectedIds.value).toContain(103)
    map.clearSelection()
    expect(map.selectedIds.value).toHaveLength(0)
  })

  it('re-enables selection edits once a failed reservation settles', async () => {
    const map = await setupWithSeatMap(3)
    map.toggleSeat(map.seats.value[0])
    map.toggleSeat(map.seats.value[1])
    vi.mocked(createBookingWithSeats).mockRejectedValue(new Error('booking-service is down'))

    await map.reserve()

    expect(map.reserving.value).toBe(false)
    map.toggleSeat(map.seats.value[2])
    expect(map.selectedIds.value).toEqual([101, 102, 103])
    map.clearSelection()
    expect(map.selectedIds.value).toHaveLength(0)
  })

  it('locks the composable while reserving: one API call for two calls, the busy label and no selection change', async () => {
    const map = await setupWithSeatMap(3)
    map.toggleSeat(map.seats.value[0])
    expect(map.reserveButtonLabel.value).toBe(RESERVE_LABEL)

    let settleBooking!: (booking: Awaited<ReturnType<typeof createBookingWithSeats>>) => void
    const pending = new Promise<Awaited<ReturnType<typeof createBookingWithSeats>>>((resolve) => {
      settleBooking = resolve
    })
    vi.mocked(createBookingWithSeats).mockReturnValue(pending)

    const first = map.reserve()
    await nextTick()
    const second = map.reserve()
    await nextTick()

    expect(map.reserving.value).toBe(true)
    expect(map.reserveButtonLabel.value).toBe(RESERVE_BUSY_LABEL)

    map.toggleSeat(map.seats.value[1])
    map.clearSelection()
    expect(map.selectedIds.value).toEqual([101])
    expect(map.canReserve.value).toBe(true)

    settleBooking({ id: 42 } as Awaited<ReturnType<typeof createBookingWithSeats>>)
    await Promise.all([first, second])

    expect(createBookingWithSeats).toHaveBeenCalledTimes(1)
    expect(createBookingWithSeats).toHaveBeenCalledWith(7, '', [101])
    expect(map.reserving.value).toBe(false)
    expect(map.reserveButtonLabel.value).toBe(RESERVE_LABEL)

    map.toggleSeat(map.seats.value[1])
    map.clearSelection()
    expect(map.selectedIds.value).toEqual([])
  })

  it('persists toggled seat ids under the event-scoped key and refreshes the entry on every change', async () => {
    const map = await setupWithSeatMap(3)

    map.toggleSeat(map.seats.value[0])
    map.toggleSeat(map.seats.value[1])
    expect(sessionStorage.getItem('seat-selection:7')).toBe('[101,102]')

    map.toggleSeat(map.seats.value[0])
    expect(sessionStorage.getItem('seat-selection:7')).toBe('[102]')

    map.clearSelection()
    expect(sessionStorage.getItem('seat-selection:7')).toBeNull()
  })

  it('restores the persisted selection on a fresh mount and never applies another event entry', async () => {
    sessionStorage.setItem('seat-selection:7', '[101,103]')
    sessionStorage.setItem('seat-selection:8', '[102]')

    const map = await setupWithSeatMap(5)

    expect(map.selectedIds.value).toEqual([101, 103])
    expect(map.selectedSeats.value).toHaveLength(2)
    expect(map.total.value).toBe(100)
    expect(map.prunedSeats.value).toHaveLength(0)
    expect(sessionStorage.getItem('seat-selection:8')).toBe('[102]')
  })

  it('drops a restored seat that is no longer free during the first load and names it through prunedSeats', async () => {
    sessionStorage.setItem('seat-selection:7', '[101,102]')
    const taken = seatMapDto(3)
    taken.seats[1] = { ...taken.seats[1], status: 'SOLD' }
    vi.mocked(fetchSeatMap).mockResolvedValue(taken)

    const map = withSetup()
    await flushPromises()

    expect(map.selectedIds.value).toEqual([101])
    expect(map.prunedSeats.value).toHaveLength(1)
    expect(map.prunedSeats.value[0]).toMatchObject({ id: 102, sectorName: 'Standard', row: 'A', number: 102 })
    expect(sessionStorage.getItem('seat-selection:7')).toBe('[101]')
  })

  it('removes the key after a successful reservation', async () => {
    const map = await setupWithSeatMap(3)
    vi.mocked(createBookingWithSeats).mockResolvedValue({ id: 42 } as Awaited<
      ReturnType<typeof createBookingWithSeats>
    >)
    map.toggleSeat(map.seats.value[0])
    expect(sessionStorage.getItem('seat-selection:7')).toBe('[101]')

    await map.reserve()

    expect(sessionStorage.getItem('seat-selection:7')).toBeNull()
  })

  it.each(['not-json', '{"ids":[101]}', '[101,"102"]', '[1.5]'])(
    'removes and ignores a corrupt persisted entry %s without crashing',
    async (corrupt) => {
      sessionStorage.setItem('seat-selection:7', corrupt)

      const map = await setupWithSeatMap(3)

      expect(map.selectedIds.value).toEqual([])
      expect(map.canReserve.value).toBe(false)
      expect(map.loadError.value).toBeNull()
      expect(sessionStorage.getItem('seat-selection:7')).toBeNull()
    },
  )

  it('caps a tampered persisted entry at MAX_SEATS restored ids', async () => {
    sessionStorage.setItem(
      'seat-selection:7',
      JSON.stringify(Array.from({ length: MAX_SEATS + 2 }, (_, i) => 101 + i)),
    )

    const map = await setupWithSeatMap(MAX_SEATS + 2)

    expect(map.selectedIds.value).toHaveLength(MAX_SEATS)
    expect(map.canReserve.value).toBe(true)
  })
})

function seatOn(row: string, number: number, status: Seat['status'] = 'FREE'): Seat {
  return { id: number * 10 + (row.charCodeAt(0) % 7), sectorId: 1, sectorName: 'Standard', row, number, status, price: 50 }
}

describe('resolveSeatFocus', () => {
  const a1 = seatOn('A', 1)
  const a2 = seatOn('A', 2)
  const a3 = seatOn('A', 3)
  const bHeld = seatOn('B', 4, 'HELD')
  const bSold = seatOn('B', 5, 'SOLD')
  const b6 = seatOn('B', 6)
  const rows: SeatRowLayout[] = [
    { row: 'A', seats: [a1, a2, a3] },
    { row: 'B', seats: [bHeld, bSold, b6] },
  ]

  it('moves to the previous/next existing free seat, skipping held and sold gaps', () => {
    expect(resolveSeatFocus(rows, a2, 'ArrowRight')).toBe(a3)
    expect(resolveSeatFocus(rows, a3, 'ArrowLeft')).toBe(a2)
    const gapFirst = seatOn('D', 1)
    const gapLast = seatOn('D', 4)
    const gapRows: SeatRowLayout[] = [
      { row: 'D', seats: [gapFirst, seatOn('D', 2, 'HELD'), seatOn('D', 3, 'SOLD'), gapLast] },
    ]
    expect(resolveSeatFocus(gapRows, gapFirst, 'ArrowRight')).toBe(gapLast)
    expect(resolveSeatFocus(gapRows, gapLast, 'ArrowLeft')).toBe(gapFirst)
  })

  it('returns no target at the row edges so focus stays on the first/last seat', () => {
    expect(resolveSeatFocus(rows, a1, 'ArrowLeft')).toBeNull()
    expect(resolveSeatFocus(rows, b6, 'ArrowRight')).toBeNull()
    expect(resolveSeatFocus(rows, b6, 'ArrowLeft')).toBeNull()
  })

  it('moves vertically to the existing free seat with the closest number of the adjacent row', () => {
    expect(resolveSeatFocus(rows, a2, 'ArrowDown')).toBe(b6)
    expect(resolveSeatFocus(rows, b6, 'ArrowUp')).toBe(a3)
  })

  it('ignores missing rows and rows without a free seat', () => {
    expect(resolveSeatFocus(rows, a1, 'ArrowUp')).toBeNull()
    expect(resolveSeatFocus(rows, b6, 'ArrowDown')).toBeNull()
    const soldOutRow: SeatRowLayout[] = [{ row: 'C', seats: [seatOn('C', 1, 'SOLD')] }]
    expect(resolveSeatFocus(soldOutRow, seatOn('C', 1, 'SOLD'), 'ArrowDown')).toBeNull()
  })

  it('jumps to the first/last free seat of the row with Home/End', () => {
    expect(resolveSeatFocus(rows, a2, 'Home')).toBe(a1)
    expect(resolveSeatFocus(rows, a2, 'End')).toBe(a3)
    expect(resolveSeatFocus(rows, bSold, 'Home')).toBe(b6)
    expect(resolveSeatFocus(rows, bSold, 'End')).toBe(b6)
  })

  it('returns no target for a seat that is not part of the given rows', () => {
    const stranger = seatOn('Z', 1)
    expect(resolveSeatFocus(rows, stranger, 'ArrowRight')).toBeNull()
    expect(resolveSeatFocus(rows, stranger, 'Home')).toBeNull()
  })
})
