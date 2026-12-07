import { request, requestVoid, type RequestOptions } from './http'

export { ApiError, type UnavailableSeat } from './http'

/** Event states as the event-service contract exposes them; the public list only ever yields `PUBLISHED` and `FINISHED`. */
export type EventStatus = 'DRAFT' | 'PUBLISHED' | 'CANCELLED' | 'FINISHED'

export interface Event {
  id: number
  name: string
  venue: string
  city: string
  description: string
  date: string
  status: EventStatus
  availableTickets: number
  price: number
}

export function fetchEvents(): Promise<Event[]> {
  return request<Event[]>('/api/events')
}

/** One published event by id; 404 for unknown or unpublished events (Problem Details). */
export function fetchEvent(id: number): Promise<Event> {
  return request<Event>(`/api/events/${id}`)
}

/** Shown for 5xx, unparseable bodies and network failures on the organizer endpoints (N3). */
export const MANAGEMENT_UNAVAILABLE_MESSAGE = 'Events are temporarily unavailable'

/**
 * Create/edit payload of the organizer endpoints. The owner is never sent: the gateway forwards
 * the verified identity of the caller. `startsAt` is an ISO-8601 local date-time.
 */
export interface EventInput {
  name: string
  description: string
  venue: string
  city: string
  startsAt: string
  price: number
  capacity: number
}

/** Full management view of an owned event, including fields the public catalogue hides. */
export interface ManagedEvent {
  id: number
  name: string
  description: string
  venue: string
  city: string
  startsAt: string
  price: number
  capacity: number
  availableTickets: number
  soldTickets: number
  status: EventStatus
  ownerId: number | null
  cancelReason: string | null
  cancellationPending: boolean
}

/** One row of "my events": an owned event in any status, without its description. */
export interface OwnedEvent {
  id: number
  name: string
  status: EventStatus
  startsAt: string
  venue: string
  city: string
  price: number
  capacity: number
  availableTickets: number
  soldTickets: number
  cancelReason: string | null
  cancellationPending: boolean
}

/** Answer of the cancel endpoint; `refundsPending` means the organizer should call again. */
export interface EventCancellation {
  status: EventStatus
  cancelReason: string | null
  refundsPending: boolean
}

function managementRequest(init: RequestInit = {}): RequestOptions {
  return { ...init, unavailableMessage: MANAGEMENT_UNAVAILABLE_MESSAGE }
}

function jsonBody(payload: object): RequestInit {
  return {
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  }
}

/** Creates a `DRAFT` event owned by the signed-in organizer; 403 without the ORGANIZER role. */
export function createEvent(input: EventInput): Promise<ManagedEvent> {
  return request<ManagedEvent>('/api/events', managementRequest({ method: 'POST', ...jsonBody(input) }))
}

/** The caller's own events in any status, newest start first; seeded events without an owner never appear. */
export function fetchMyEvents(): Promise<OwnedEvent[]> {
  return request<OwnedEvent[]>('/api/events/mine', managementRequest())
}

/** Full details of an owned event; 404 also for an event of another organizer (req 4.3). */
export function fetchMyEvent(id: number): Promise<ManagedEvent> {
  return request<ManagedEvent>(`/api/events/${id}/management`, managementRequest())
}

/** Rewrites every editable field of an owned draft or published event. */
export function updateEvent(id: number, input: EventInput): Promise<ManagedEvent> {
  return request<ManagedEvent>(
    `/api/events/${id}/management`,
    managementRequest({ method: 'PUT', ...jsonBody(input) }),
  )
}

/** Removes an owned draft that sold no tickets; 409 tells the caller to cancel instead. */
export function deleteEvent(id: number): Promise<void> {
  return requestVoid(`/api/events/${id}/management`, managementRequest({ method: 'DELETE' }))
}

/** Publishes an owned draft; 400 when it starts in the past, 409 from any other status. */
export function publishEvent(id: number): Promise<ManagedEvent> {
  return request<ManagedEvent>(`/api/events/${id}/publish`, managementRequest({ method: 'POST' }))
}

/**
 * Cancels an owned published event with a reason and triggers the refunds of its reservations.
 * Resolves with `refundsPending` true when the answer was 202, i.e. the sweep has to be retried.
 */
export function cancelEvent(id: number, reason: string): Promise<EventCancellation> {
  return request<EventCancellation>(
    `/api/events/${id}/cancel`,
    managementRequest({ method: 'POST', ...jsonBody({ reason }) }),
  )
}
