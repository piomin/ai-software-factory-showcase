import { describe, it, expect, vi, beforeEach } from 'vitest'

import { fetchSeatMap, type SeatMap } from './seats'
import { ApiError, DEFAULT_UNAVAILABLE_MESSAGE } from './http'

const seatMap: SeatMap = {
  eventId: 7,
  sectors: [
    { id: 1, name: 'Standard', price: 50 },
    { id: 2, name: 'VIP', price: 129.99 },
  ],
  seats: [
    { id: 10, sectorId: 1, sectorName: 'Standard', row: 'A', number: 1, status: 'FREE', price: 50 },
    { id: 11, sectorId: 1, sectorName: 'Standard', row: 'A', number: 2, status: 'HELD', price: 50 },
    { id: 20, sectorId: 2, sectorName: 'VIP', row: 'B', number: 1, status: 'SOLD', price: 129.99 },
  ],
}

function mockResponse(status: number, body: unknown, jsonFails = false): void {
  const json = async () => {
    if (jsonFails) {
      throw new SyntaxError('Unexpected token < in JSON at position 0')
    }
    return body
  }
  vi.spyOn(globalThis, 'fetch').mockResolvedValue({
    ok: status >= 200 && status < 300,
    status,
    json,
  } as Response)
}

async function expectRejection(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise
  } catch (reason: unknown) {
    return reason as ApiError
  }
  throw new Error('Expected the call to reject')
}

describe('seats api client', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  describe('fetchSeatMap', () => {
    it('parses the sectors and seats with their prices and statuses', async () => {
      mockResponse(200, seatMap)

      const result = await fetchSeatMap(7)

      expect(result).toEqual(seatMap)
      expect(result.sectors).toEqual([
        { id: 1, name: 'Standard', price: 50 },
        { id: 2, name: 'VIP', price: 129.99 },
      ])
      expect(result.seats.map((seat) => seat.status)).toEqual(['FREE', 'HELD', 'SOLD'])
      expect(result.seats.map((seat) => seat.price)).toEqual([50, 50, 129.99])
    })

    it('gets the seat map from the event seats path', async () => {
      mockResponse(200, seatMap)

      await fetchSeatMap(7)

      expect(globalThis.fetch).toHaveBeenCalledWith('/api/events/7/seats', {})
    })

    it('maps a 500 response to the default unavailable message', async () => {
      mockResponse(500, { title: 'Internal Server Error', detail: 'database is down', status: 500 })

      const error = await expectRejection(fetchSeatMap(7))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.message).toBe(DEFAULT_UNAVAILABLE_MESSAGE)
      expect(error.status).toBe(500)
      expect(error.message).not.toContain('database')
      expect(error.unavailableSeats).toEqual([])
    })

    it('maps an unparseable error body to the default unavailable message', async () => {
      mockResponse(502, '<html>Boom</html>', true)

      const error = await expectRejection(fetchSeatMap(7))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.message).toBe(DEFAULT_UNAVAILABLE_MESSAGE)
      expect(error.status).toBe(502)
    })
  })
})
