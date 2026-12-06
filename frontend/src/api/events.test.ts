import { describe, it, expect, vi, beforeEach } from 'vitest'

import { fetchEvent, fetchEvents } from './events'
import { ApiError, DEFAULT_UNAVAILABLE_MESSAGE } from './http'

const mockEvents = [
  { id: 1, name: 'Rock Fest 2025', venue: 'Main Stadium', city: 'Warsaw', description: 'Doors open at 19:00.', date: '2025-06-15', status: 'PUBLISHED', availableTickets: 5000, price: 50 },
  { id: 2, name: 'Jazz Evening', venue: 'Blue Note Club', city: 'Warsaw', description: 'Doors open at 19:00.', date: '2025-07-20', status: 'PUBLISHED', availableTickets: 200, price: 129.99 },
]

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

describe('fetchEvents', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('returns list of events on successful response', async () => {
    mockResponse(200, mockEvents)

    const result = await fetchEvents()

    expect(result).toEqual(mockEvents)
    expect(globalThis.fetch).toHaveBeenCalledWith('/api/events', {})
  })

  it('handles empty list as valid result', async () => {
    mockResponse(200, [])

    const result = await fetchEvents()

    expect(result).toEqual([])
  })

  it('surfaces the server detail of a 404 problem response', async () => {
    mockResponse(404, { title: 'Not Found', detail: 'Event 99 does not exist', status: 404 })

    const error = await expectRejection(fetchEvents())

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('Event 99 does not exist')
    expect(error.status).toBe(404)
  })

  it('maps a 500 response to the availability message', async () => {
    mockResponse(500, { title: 'Internal Server Error', detail: 'event-service is down', status: 500 })

    const error = await expectRejection(fetchEvents())

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe(DEFAULT_UNAVAILABLE_MESSAGE)
    expect(error.status).toBe(500)
    expect(error.message).not.toContain('event-service')
  })

  it('maps an unparseable success body to the availability message', async () => {
    mockResponse(200, '<html>Boom</html>', true)

    const error = await expectRejection(fetchEvents())

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe(DEFAULT_UNAVAILABLE_MESSAGE)
  })

  it('maps a network failure to the availability message', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'))

    const error = await expectRejection(fetchEvents())

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe(DEFAULT_UNAVAILABLE_MESSAGE)
    expect(error.status).toBe(0)
  })
})

describe('fetchEvent', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('gets one event from the details endpoint', async () => {
    mockResponse(200, mockEvents[1])

    const result = await fetchEvent(2)

    expect(result).toEqual(mockEvents[1])
    expect(globalThis.fetch).toHaveBeenCalledWith('/api/events/2', {})
  })

  it('surfaces the server detail of a 404 problem response', async () => {
    mockResponse(404, { title: 'Not Found', detail: 'Event 99 does not exist', status: 404 })

    const error = await expectRejection(fetchEvent(99))

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('Event 99 does not exist')
    expect(error.status).toBe(404)
  })
})
