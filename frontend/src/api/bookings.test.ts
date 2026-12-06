import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

import {
  ApiError,
  cancelBooking,
  createBooking,
  createBookingWithSeats,
  fetchBooking,
  fetchMyBookings,
  payBooking,
  type Booking,
  type PaymentResult,
} from './bookings'
import { registerAuthContext } from './http'

const pendingBooking: Booking = {
  id: 42,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 2,
  status: 'PENDING_PAYMENT',
  amount: 259.98,
  expiresAt: '2025-06-15T10:15:00',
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

function lastRequest(): { path: string; init: RequestInit } {
  const calls = vi.mocked(globalThis.fetch).mock.calls
  const [path, init] = calls[calls.length - 1]
  return { path: String(path), init: (init ?? {}) as RequestInit }
}

describe('bookings api client', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  afterEach(() => {
    registerAuthContext(null)
  })

  describe('createBooking', () => {
    it('posts the booking without a customer name and returns the created booking', async () => {
      mockResponse(201, pendingBooking)

      const result = await createBooking({ eventId: 7, tickets: 2 })

      expect(result).toEqual(pendingBooking)
      const { path, init } = lastRequest()
      expect(path).toBe('/api/bookings')
      expect(init.method).toBe('POST')
      expect(init.headers).toEqual({ 'Content-Type': 'application/json' })
      expect(init.body).toBe(JSON.stringify({ eventId: 7, tickets: 2 }))
    })

    it('never sends a customerName key: the owner comes from the caller identity', async () => {
      mockResponse(201, pendingBooking)

      await createBooking({ eventId: 7, tickets: 3 })

      const body = JSON.parse(String(lastRequest().init.body)) as Record<string, unknown>
      expect(Object.keys(body).sort()).toEqual(['eventId', 'tickets'])
      expect(body).not.toHaveProperty('customerName')
    })

    it('sends the Bearer token of the signed-in customer on the booking call', async () => {
      registerAuthContext({ getToken: () => 'jwt-signed-in' })
      mockResponse(201, pendingBooking)

      await createBooking({ eventId: 7, tickets: 2 })

      const { init } = lastRequest()
      expect(new Headers(init.headers).get('Authorization')).toBe('Bearer jwt-signed-in')
    })
  })

  describe('fetchMyBookings', () => {
    it('gets the caller\'s bookings from the list endpoint', async () => {
      const list: Booking[] = [pendingBooking, { ...pendingBooking, id: 41, customerName: 'Ada Lovelace' }]
      mockResponse(200, list)

      const result = await fetchMyBookings()

      expect(result).toEqual(list)
      const { path, init } = lastRequest()
      expect(path).toBe('/api/bookings')
      expect(init.method).toBeUndefined()
    })
  })

  describe('fetchBooking', () => {
    it('gets the booking by id', async () => {
      const confirmed: Booking = { ...pendingBooking, status: 'CONFIRMED', expiresAt: null }
      mockResponse(200, confirmed)

      const result = await fetchBooking(42)

      expect(result).toEqual(confirmed)
      const { path, init } = lastRequest()
      expect(path).toBe('/api/bookings/42')
      expect(init.method).toBeUndefined()
    })
  })

  describe('payBooking', () => {
    it('posts card details and returns the payment result', async () => {
      const payment: PaymentResult = {
        paymentId: 900,
        status: 'SUCCESS',
        amount: 259.98,
        cardLast4: '1111',
        reason: null,
      }
      mockResponse(200, payment)
      const card = { cardNumber: '4242424242421111', holderName: 'Ada Lovelace', expiry: '12/30', cvv: '123' }

      const result = await payBooking(42, card)

      expect(result).toEqual(payment)
      const { path, init } = lastRequest()
      expect(path).toBe('/api/bookings/42/payments')
      expect(init.method).toBe('POST')
      expect(init.body).toBe(JSON.stringify(card))
    })
  })

  describe('cancelBooking', () => {
    it('posts the cancellation and returns the cancelled booking', async () => {
      const cancelled: Booking = { ...pendingBooking, status: 'CANCELLED' }
      mockResponse(200, cancelled)

      const result = await cancelBooking(42)

      expect(result).toEqual(cancelled)
      const { path, init } = lastRequest()
      expect(path).toBe('/api/bookings/42/cancel')
      expect(init.method).toBe('POST')
    })
  })

  describe('createBookingWithSeats', () => {
    const seatBooking: Booking = {
      ...pendingBooking,
      seats: [
        { seatId: 10, sectorName: 'Standard', row: 'A', number: 1, price: 50 },
        { seatId: 11, sectorName: 'Standard', row: 'A', number: 2, price: 50 },
      ],
    }

    it('posts the event id and the selected seat ids and returns the booking with its seats', async () => {
      mockResponse(201, seatBooking)

      const result = await createBookingWithSeats(7, 'Ada Lovelace', [10, 11])

      expect(result).toEqual(seatBooking)
      expect(result.seats).toEqual([
        { seatId: 10, sectorName: 'Standard', row: 'A', number: 1, price: 50 },
        { seatId: 11, sectorName: 'Standard', row: 'A', number: 2, price: 50 },
      ])
      const { path, init } = lastRequest()
      expect(path).toBe('/api/bookings')
      expect(init.method).toBe('POST')
      expect(init.body).toBe(JSON.stringify({ eventId: 7, seats: [10, 11] }))
    })

    it('never sends a customerName key: the gateway injects the verified identity', async () => {
      mockResponse(201, seatBooking)

      await createBookingWithSeats(7, 'Ada Lovelace', [10, 11])

      const body = JSON.parse(String(lastRequest().init.body)) as Record<string, unknown>
      expect(Object.keys(body).sort()).toEqual(['eventId', 'seats'])
      expect(body).not.toHaveProperty('customerName')
    })

    it('exposes the server detail and the unavailable seat ids of a 409 seat conflict', async () => {
      mockResponse(409, {
        title: 'Conflict',
        detail: 'seat 11 (Standard A2) is SOLD',
        status: 409,
        unavailableSeats: [
          { id: 11, sectorName: 'Standard', row: 'A', number: 2, status: 'SOLD' },
          { id: 22, sectorName: 'VIP', row: 'B', number: 3, status: 'HELD' },
        ],
      })

      const error = await expectRejection(createBookingWithSeats(7, 'Ada Lovelace', [10, 11]))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.status).toBe(409)
      expect(error.detail).toBe('seat 11 (Standard A2) is SOLD')
      expect(error.unavailableSeats).toEqual([
        { id: 11, sectorName: 'Standard', row: 'A', number: 2, status: 'SOLD' },
        { id: 22, sectorName: 'VIP', row: 'B', number: 3, status: 'HELD' },
      ])
      expect(error.unavailableSeats.map((seat) => seat.id)).toEqual([11, 22])
    })

    it('maps a 503 seat booking to the unavailable message with no unavailable seats', async () => {
      mockResponse(503, {
        title: 'Service Unavailable',
        detail: 'event-service is down',
        status: 503,
      })

      const error = await expectRejection(createBookingWithSeats(7, 'Ada Lovelace', [10, 11]))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.message).toBe('Payments are temporarily unavailable')
      expect(error.status).toBe(503)
      expect(error.unavailableSeats).toEqual([])
    })
  })

  it('surfaces the server detail of a 409 problem response', async () => {
    mockResponse(409, {
      title: 'Conflict',
      detail: 'Booking 42 has already been paid',
      status: 409,
    })

    const error = await expectRejection(
      payBooking(42, { cardNumber: '4242424242421111', holderName: 'Ada Lovelace', expiry: '12/30', cvv: '123' }),
    )

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('Booking 42 has already been paid')
    expect(error.detail).toBe('Booking 42 has already been paid')
    expect(error.title).toBe('Conflict')
    expect(error.status).toBe(409)
  })

  it('maps a 503 problem response to the unavailable message', async () => {
    mockResponse(503, {
      title: 'Service Unavailable',
      detail: 'event-service is down',
      status: 503,
    })

    const error = await expectRejection(createBooking({ eventId: 7, tickets: 2 }))

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('Payments are temporarily unavailable')
    expect(error.status).toBe(503)
    expect(error.message).not.toContain('event-service')
  })

  it('maps a network failure to the unavailable message', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'))

    const error = await expectRejection(fetchBooking(42))

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('Payments are temporarily unavailable')
    expect(error.status).toBe(0)
  })

  it('maps an unparseable error body to the unavailable message', async () => {
    mockResponse(500, '<html>Boom</html>', true)

    const error = await expectRejection(cancelBooking(42))

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('Payments are temporarily unavailable')
    expect(error.status).toBe(500)
  })
})
