import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

import {
  UNAVAILABLE_MESSAGE,
  checkInTicket,
  fetchBookingTickets,
  fetchEventTickets,
  type BookingTicket,
  type OrganizerTicketList,
  type TicketCheckIn,
} from './tickets'
import { ApiError, registerAuthContext } from './http'

const bookingTicket: BookingTicket = {
  code: 'TCK-7f3a-9c21',
  status: 'VALID',
  seat: 'Parterre A 1',
  event: {
    id: 7,
    name: 'Rock Fest 2026',
    venue: 'Main Stadium',
    city: 'Warsaw',
    date: '2026-06-15',
    startsAt: '2026-06-15T19:30:00',
  },
}

const countTicket: BookingTicket = {
  ...bookingTicket,
  code: 'TCK-0000-0001',
  seat: null,
  event: { ...bookingTicket.event, date: null, startsAt: null },
}

const checkIn: TicketCheckIn = {
  guestName: 'Ada Lovelace',
  seat: 'Parterre A 1',
  checkedInAt: '2026-06-01T16:00:00',
}

const organizerList: OrganizerTicketList = {
  issued: 2,
  checkedIn: 1,
  remaining: 1,
  tickets: [
    { guestName: 'Ada Lovelace', seat: 'Parterre A 1', status: 'USED', checkedInAt: '2026-06-01T16:00:00' },
    { guestName: 'Alan Turing', seat: null, status: 'VALID', checkedInAt: null },
    { guestName: 'Grace Hopper', seat: 'Balcony B 4', status: 'VOID', checkedInAt: null },
  ],
}

function mockResponse(status: number, body: unknown): void {
  vi.spyOn(globalThis, 'fetch').mockResolvedValue({
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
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

describe('tickets api client', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  afterEach(() => {
    registerAuthContext(null)
  })

  describe('fetchBookingTickets', () => {
    it('gets the tickets of a confirmed booking with the live event data', async () => {
      mockResponse(200, [bookingTicket])

      const result = await fetchBookingTickets(42)

      expect(result).toEqual([bookingTicket])
      expect(result[0].status).toBe('VALID')
      expect(result[0].event.startsAt).toBe('2026-06-15T19:30:00')
      const { path, init } = lastRequest()
      expect(path).toBe('/api/bookings/42/tickets')
      expect(init.method).toBeUndefined()
    })

    it('keeps the nullable seat and event fields of a count-based ticket null', async () => {
      mockResponse(200, [countTicket])

      const result = await fetchBookingTickets(42)

      expect(result[0].seat).toBeNull()
      expect(result[0].event.date).toBeNull()
      expect(result[0].event.startsAt).toBeNull()
    })

    it('sends the Bearer token of the signed-in customer', async () => {
      registerAuthContext({ getToken: () => 'jwt-customer' })
      mockResponse(200, [bookingTicket])

      await fetchBookingTickets(42)

      const { init } = lastRequest()
      expect(new Headers(init.headers).get('Authorization')).toBe('Bearer jwt-customer')
    })

    it('surfaces the 409 of a booking that is not confirmed', async () => {
      mockResponse(409, {
        title: 'Booking Not Confirmed',
        detail: 'tickets exist only for a confirmed reservation',
        status: 409,
      })

      const error = await expectRejection(fetchBookingTickets(42))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.status).toBe(409)
      expect(error.title).toBe('Booking Not Confirmed')
      expect(error.message).toBe('tickets exist only for a confirmed reservation')
    })

    it('surfaces the 404 of a booking that is not the caller\'s', async () => {
      mockResponse(404, {
        title: 'Not Found',
        detail: 'booking 42 not found for this customer',
        status: 404,
      })

      const error = await expectRejection(fetchBookingTickets(42))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.status).toBe(404)
      expect(error.detail).toBe('booking 42 not found for this customer')
    })
  })

  describe('checkInTicket', () => {
    it('posts the code in the body only and returns the admitted guest', async () => {
      mockResponse(200, checkIn)

      const result = await checkInTicket(7, 'TCK-7f3a-9c21')

      expect(result).toEqual(checkIn)
      const { path, init } = lastRequest()
      expect(path).toBe('/api/events/7/check-in')
      expect(init.method).toBe('POST')
      expect(init.headers).toEqual({ 'Content-Type': 'application/json' })
      expect(init.body).toBe(JSON.stringify({ code: 'TCK-7f3a-9c21' }))
      expect(path).not.toContain('TCK-7f3a-9c21')
    })

    it('reports a null seat for a count-based reservation', async () => {
      mockResponse(200, { ...checkIn, seat: null })

      const result = await checkInTicket(7, 'TCK-0000-0001')

      expect(result.seat).toBeNull()
      expect(result.checkedInAt).toBe('2026-06-01T16:00:00')
    })

    it('sends the Bearer token of the signed-in organizer', async () => {
      registerAuthContext({ getToken: () => 'jwt-organizer' })
      mockResponse(200, checkIn)

      await checkInTicket(7, 'TCK-7f3a-9c21')

      const { init } = lastRequest()
      expect(new Headers(init.headers).get('Authorization')).toBe('Bearer jwt-organizer')
    })

    it('maps a 409 already-checked-in to the title and first check-in time of the problem', async () => {
      mockResponse(409, {
        title: 'Ticket Already Checked In',
        detail: 'ticket was already checked in at 2026-06-01T16:00:00',
        status: 409,
        checkedInAt: '2026-06-01T16:00:00',
      })

      const error = await expectRejection(checkInTicket(7, 'TCK-7f3a-9c21'))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.status).toBe(409)
      expect(error.title).toBe('Ticket Already Checked In')
      expect(error.detail).toBe('ticket was already checked in at 2026-06-01T16:00:00')
    })

    it('maps a 409 voided ticket to its own title', async () => {
      mockResponse(409, {
        title: 'Ticket Voided',
        detail: 'this ticket was voided and cannot be checked in',
        status: 409,
      })

      const error = await expectRejection(checkInTicket(7, 'TCK-7f3a-9c21'))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.status).toBe(409)
      expect(error.title).toBe('Ticket Voided')
    })

    it('maps a 409 closed check-in window to the server detail', async () => {
      mockResponse(409, {
        title: 'Check-in Window',
        detail: 'the check-in window for this event has closed',
        status: 409,
      })

      const error = await expectRejection(checkInTicket(7, 'TCK-7f3a-9c21'))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.status).toBe(409)
      expect(error.title).toBe('Check-in Window')
      expect(error.message).toBe('the check-in window for this event has closed')
    })

    it('maps a 404 unknown or foreign-event code to the indistinguishable not-found detail', async () => {
      mockResponse(404, {
        title: 'Ticket Not Found',
        detail: 'ticket not found for this event',
        status: 404,
      })

      const error = await expectRejection(checkInTicket(7, 'TCK-unknown-0000'))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.status).toBe(404)
      expect(error.title).toBe('Ticket Not Found')
      expect(error.detail).toBe('ticket not found for this event')
    })

    it('maps a 503 event-service failure to the unavailable message without leaking the detail', async () => {
      mockResponse(503, {
        title: 'Service Unavailable',
        detail: 'event-service is down',
        status: 503,
      })

      const error = await expectRejection(checkInTicket(7, 'TCK-7f3a-9c21'))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.status).toBe(503)
      expect(error.message).toBe(UNAVAILABLE_MESSAGE)
      expect(error.message).not.toContain('event-service')
    })
  })

  describe('fetchEventTickets', () => {
    it('gets the counters and the code-free rows of the organizer roster', async () => {
      mockResponse(200, organizerList)

      const result = await fetchEventTickets(7)

      expect(result).toEqual(organizerList)
      expect(result.issued).toBe(2)
      expect(result.checkedIn).toBe(1)
      expect(result.remaining).toBe(1)
      expect(result.tickets).toHaveLength(3)
      const voidRow = result.tickets.find((row) => row.status === 'VOID')
      expect(voidRow?.checkedInAt).toBeNull()
      expect(voidRow).not.toHaveProperty('code')
      const { path, init } = lastRequest()
      expect(path).toBe('/api/events/7/tickets')
      expect(init.method).toBeUndefined()
    })

    it('sends the Bearer token of the signed-in organizer', async () => {
      registerAuthContext({ getToken: () => 'jwt-organizer' })
      mockResponse(200, organizerList)

      await fetchEventTickets(7)

      const { init } = lastRequest()
      expect(new Headers(init.headers).get('Authorization')).toBe('Bearer jwt-organizer')
    })

    it('maps a 404 event of another organizer to the not-found problem', async () => {
      mockResponse(404, {
        title: 'Event Not Found',
        detail: 'event 7 not found',
        status: 404,
      })

      const error = await expectRejection(fetchEventTickets(7))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.status).toBe(404)
      expect(error.title).toBe('Event Not Found')
      expect(error.detail).toBe('event 7 not found')
    })

    it('maps a 503 event-service failure to the unavailable message', async () => {
      mockResponse(503, {
        title: 'Service Unavailable',
        detail: 'event-service is down',
        status: 503,
      })

      const error = await expectRejection(fetchEventTickets(7))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.status).toBe(503)
      expect(error.message).toBe(UNAVAILABLE_MESSAGE)
      expect(error.message).not.toContain('event-service')
    })
  })

  it('maps a network failure to the unavailable message', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'))

    const error = await expectRejection(fetchBookingTickets(42))

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe(UNAVAILABLE_MESSAGE)
    expect(error.status).toBe(0)
  })
})
