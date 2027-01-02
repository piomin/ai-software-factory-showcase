import { describe, it, expect, vi, beforeEach } from 'vitest'

import {
  cancelEvent,
  createEvent,
  deleteEvent,
  fetchEvent,
  fetchEvents,
  fetchMyEvent,
  fetchMyEvents,
  publishEvent,
  updateEvent,
  MANAGEMENT_UNAVAILABLE_MESSAGE,
} from './events'
import { ApiError, DEFAULT_UNAVAILABLE_MESSAGE } from './http'
import { type AuthResult } from './auth'
import { resetAuth, useAuth } from '../composables/useAuth'

const mockEvents = [
  { id: 1, name: 'Rock Fest 2025', venue: 'Main Stadium', city: 'Warsaw', description: 'Doors open at 19:00.', date: '2025-06-15', status: 'PUBLISHED', availableTickets: 5000, price: 50 },
  { id: 2, name: 'Jazz Evening', venue: 'Blue Note Club', city: 'Warsaw', description: 'Doors open at 19:00.', date: '2025-07-20', status: 'PUBLISHED', availableTickets: 200, price: 129.99 },
]

const organizerLogin: AuthResult = {
  token: 'jwt-organizer',
  expiresInSeconds: 3600,
  displayName: 'Ada Lovelace',
  role: 'ORGANIZER',
}

const managedEvent = {
  id: 7,
  name: 'Rock Fest 2026',
  description: 'Three stages, forty bands.',
  venue: 'Main Stadium',
  city: 'Warsaw',
  startsAt: '2026-06-15T19:00:00',
  price: 50,
  capacity: 5000,
  availableTickets: 5000,
  soldTickets: 0,
  status: 'DRAFT',
  ownerId: 7,
  cancelReason: null,
  cancellationPending: false,
}

const ownedEvent = {
  id: 7,
  name: 'Rock Fest 2026',
  status: 'DRAFT',
  startsAt: '2026-06-15T19:00:00',
  venue: 'Main Stadium',
  city: 'Warsaw',
  price: 50,
  capacity: 5000,
  availableTickets: 5000,
  soldTickets: 0,
  cancelReason: null,
  cancellationPending: false,
}

const eventInput = {
  name: 'Rock Fest 2026',
  description: 'Three stages, forty bands.',
  venue: 'Main Stadium',
  city: 'Warsaw',
  startsAt: '2026-06-15T19:00:00',
  price: 50,
  capacity: 5000,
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

function mockNoContent(status = 204): void {
  mockResponse(status, null, true)
}

function requests(): { path: string; init: RequestInit }[] {
  return vi.mocked(globalThis.fetch).mock.calls.map(([path, init]) => ({
    path: String(path),
    init: (init ?? {}) as RequestInit,
  }))
}

function lastRequest(): { path: string; init: RequestInit } {
  const all = requests()
  return all[all.length - 1]
}

function authHeader(): string | null {
  return new Headers(lastRequest().init.headers).get('Authorization')
}

function contentType(): string | null {
  return new Headers(lastRequest().init.headers).get('Content-Type')
}

async function expectRejection(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise
  } catch (reason: unknown) {
    return reason as ApiError
  }
  throw new Error('Expected the call to reject')
}

async function signInAsOrganizer(): Promise<void> {
  mockResponse(200, organizerLogin)
  await useAuth().login('ada@example.com', 'secret1234')
  vi.mocked(globalThis.fetch).mockClear()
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

describe('organizer api client', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
  })

  it('createEvent posts the payload and returns the created draft', async () => {
    await signInAsOrganizer()
    mockResponse(201, managedEvent)

    const result = await createEvent(eventInput)

    expect(result).toEqual(managedEvent)
    const { path, init } = lastRequest()
    expect(path).toBe('/api/events')
    expect(init.method).toBe('POST')
    expect(contentType()).toBe('application/json')
    expect(init.body).toBe(JSON.stringify(eventInput))
    expect(authHeader()).toBe('Bearer jwt-organizer')
  })

  it('fetchMyEvents gets the caller-owned events with the bearer token', async () => {
    await signInAsOrganizer()
    mockResponse(200, [ownedEvent])

    const result = await fetchMyEvents()

    expect(result).toEqual([ownedEvent])
    const { path, init } = lastRequest()
    expect(path).toBe('/api/events/mine')
    expect(init.method).toBeUndefined()
    expect(authHeader()).toBe('Bearer jwt-organizer')
  })

  it('fetchMyEvent reads the management view of one owned event', async () => {
    await signInAsOrganizer()
    mockResponse(200, managedEvent)

    const result = await fetchMyEvent(7)

    expect(result).toEqual(managedEvent)
    const { path, init } = lastRequest()
    expect(path).toBe('/api/events/7/management')
    expect(init.method).toBeUndefined()
    expect(authHeader()).toBe('Bearer jwt-organizer')
  })

  it('updateEvent puts the payload on the management endpoint', async () => {
    await signInAsOrganizer()
    mockResponse(200, { ...managedEvent, name: 'Rock Fest 2027' })

    const result = await updateEvent(7, { ...eventInput, name: 'Rock Fest 2027' })

    expect(result.name).toBe('Rock Fest 2027')
    const { path, init } = lastRequest()
    expect(path).toBe('/api/events/7/management')
    expect(init.method).toBe('PUT')
    expect(contentType()).toBe('application/json')
    expect(init.body).toBe(JSON.stringify({ ...eventInput, name: 'Rock Fest 2027' }))
    expect(authHeader()).toBe('Bearer jwt-organizer')
  })

  it('deleteEvent sends DELETE and resolves without parsing a body', async () => {
    await signInAsOrganizer()
    mockNoContent()

    await expect(deleteEvent(7)).resolves.toBeUndefined()

    const { path, init } = lastRequest()
    expect(path).toBe('/api/events/7/management')
    expect(init.method).toBe('DELETE')
    expect(authHeader()).toBe('Bearer jwt-organizer')
  })

  it('publishEvent posts to the publish endpoint', async () => {
    await signInAsOrganizer()
    mockResponse(200, { ...managedEvent, status: 'PUBLISHED' })

    const result = await publishEvent(7)

    expect(result.status).toBe('PUBLISHED')
    const { path, init } = lastRequest()
    expect(path).toBe('/api/events/7/publish')
    expect(init.method).toBe('POST')
    expect(init.body).toBeUndefined()
    expect(authHeader()).toBe('Bearer jwt-organizer')
  })

  it('cancelEvent posts the reason and reports pending refunds', async () => {
    await signInAsOrganizer()
    mockResponse(202, { status: 'CANCELLED', cancelReason: 'Venue flooded', refundsPending: true })

    const result = await cancelEvent(7, 'Venue flooded')

    expect(result).toEqual({ status: 'CANCELLED', cancelReason: 'Venue flooded', refundsPending: true })
    const { path, init } = lastRequest()
    expect(path).toBe('/api/events/7/cancel')
    expect(init.method).toBe('POST')
    expect(contentType()).toBe('application/json')
    expect(init.body).toBe(JSON.stringify({ reason: 'Venue flooded' }))
    expect(authHeader()).toBe('Bearer jwt-organizer')
  })

  it('sends no Authorization header while signed out', async () => {
    mockResponse(201, managedEvent)

    await createEvent(eventInput)

    expect(contentType()).toBe('application/json')
    expect(authHeader()).toBeNull()
  })

  it('surfaces a 403 problem so the screen can show a permission message', async () => {
    await signInAsOrganizer()
    mockResponse(403, { title: 'Forbidden', detail: 'Requires the ORGANIZER role', status: 403 })

    const error = await expectRejection(fetchMyEvents())

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('Requires the ORGANIZER role')
    expect(error.detail).toBe('Requires the ORGANIZER role')
    expect(error.status).toBe(403)
    expect(error.fieldErrors).toEqual({})
  })

  it('surfaces the 404 detail of an event owned by somebody else', async () => {
    await signInAsOrganizer()
    mockResponse(404, { title: 'Not Found', detail: 'Event 7 does not exist', status: 404 })

    const error = await expectRejection(fetchMyEvent(7))

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('Event 7 does not exist')
    expect(error.status).toBe(404)
  })

  it('exposes the RFC 9457 errors map of a 400 as fieldErrors', async () => {
    await signInAsOrganizer()
    mockResponse(400, {
      title: 'Bad Request',
      detail: 'name must not be blank',
      status: 400,
      errors: { name: 'must not be blank', capacity: 'must be greater than or equal to 1' },
    })

    const error = await expectRejection(createEvent({ ...eventInput, name: '', capacity: 0 }))

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('name must not be blank')
    expect(error.status).toBe(400)
    expect(error.fieldErrors).toEqual({
      name: 'must not be blank',
      capacity: 'must be greater than or equal to 1',
    })
  })

  it('ignores malformed entries of the errors map', async () => {
    await signInAsOrganizer()
    mockResponse(400, {
      title: 'Bad Request',
      detail: 'startsAt must be a date',
      status: 400,
      errors: { startsAt: 'must be a date', nested: { unexpected: true }, count: 3 },
    })

    const error = await expectRejection(updateEvent(7, eventInput))

    expect(error.fieldErrors).toEqual({ startsAt: 'must be a date' })
  })

  it('maps a 500 organizer response to the events availability message', async () => {
    await signInAsOrganizer()
    mockResponse(500, { title: 'Internal Server Error', detail: 'event-service is down', status: 500 })

    const error = await expectRejection(publishEvent(7))

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe(MANAGEMENT_UNAVAILABLE_MESSAGE)
    expect(error.status).toBe(500)
    expect(error.message).not.toContain('event-service')
  })
})
