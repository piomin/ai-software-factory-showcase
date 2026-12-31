import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'

import { createBookingWithSeats } from '../api/bookings'
import { fetchSeatMap } from '../api/seats'
import type { Seat, SeatMap as SeatMapDto } from '../api/seats'
import { MAX_SEATS, SEAT_LIMIT_MESSAGE, useSeatMap } from './useSeatMap'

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

  it('reserves without a client-side customer name, keeping the API signature', async () => {
    const map = await setupWithSeatMap(3)
    vi.mocked(createBookingWithSeats).mockResolvedValue({ id: 42 } as Awaited<
      ReturnType<typeof createBookingWithSeats>
    >)

    map.toggleSeat(map.seats.value[0])
    await map.reserve()

    expect(createBookingWithSeats).toHaveBeenCalledWith(7, '', [101])
  })
})
