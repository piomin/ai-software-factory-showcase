import { request, type RequestOptions } from './http'

export { ApiError } from './http'

/** Ticket lifecycle states as the booking-service contract exposes them (#220). */
export type TicketStatus = 'VALID' | 'USED' | 'VOID'

/**
 * Current event data attached to a customer ticket (#237). Read live from event-service, not a
 * booking-time snapshot. `date` is the event day and `startsAt` local wall time; both can be null
 * when event-service runs without them. Spring serializes date-times with seconds, e.g.
 * `2026-06-15T19:30:00`.
 */
export interface TicketEvent {
  id: number
  name: string
  venue: string
  city: string
  date: string | null
  startsAt: string | null
}

/**
 * One ticket of the caller's own confirmed booking (#237). The `code` is the door credential: it
 * is revealed here because the owner may see it, and it must never be logged or put in a URL.
 */
export interface BookingTicket {
  code: string
  status: TicketStatus
  /** Seat label ("sector row number") or null for a count-based reservation. */
  seat: string | null
  event: TicketEvent
}

/** Answer of a successful check-in (#248); the code is not repeated back, the caller holds it. */
export interface TicketCheckIn {
  guestName: string
  /** Seat label or null for a count-based reservation. */
  seat: string | null
  /** Check-in time in UTC, e.g. `2026-06-01T16:00:00`. */
  checkedInAt: string
}

/** Headline counters of the organizer ticket list (#251); VOID tickets are excluded from all. */
export interface OrganizerTicketCounters {
  /** Tickets ever issued, voided ones excluded: `VALID + USED`. */
  issued: number
  /** Tickets currently admitted: `USED`. */
  checkedIn: number
  /** Tickets still scannable: `VALID` only. */
  remaining: number
}

/**
 * One row of the organizer roster (#251). Deliberately no ticket code - the list is a roster, not
 * a door credential. VOID rows are included with their status so the roster stays complete.
 */
export interface OrganizerTicketRow {
  guestName: string
  /** Seat label or null for a count-based reservation. */
  seat: string | null
  status: TicketStatus
  /** Check-in time in UTC, null while the ticket was never scanned. */
  checkedInAt: string | null
}

/** Full answer of the organizer ticket list endpoint: counters plus the code-free rows. */
export interface OrganizerTicketList extends OrganizerTicketCounters {
  tickets: OrganizerTicketRow[]
}

/** Shown for 5xx, unparseable bodies and network failures (N3). */
export const UNAVAILABLE_MESSAGE = 'Tickets are temporarily unavailable'

function ticketRequest<T>(path: string, init: RequestInit = {}): Promise<T> {
  const options: RequestOptions = { ...init, unavailableMessage: UNAVAILABLE_MESSAGE }
  return request<T>(path, options)
}

/**
 * The tickets of one of the caller's own confirmed bookings, codes included (#237). A 404 means
 * the booking is unknown or not the caller's; a 409 (title "Booking Not Confirmed") that it is not
 * CONFIRMED, so cancelled or expired bookings never yield a ticket list.
 */
export function fetchBookingTickets(id: number): Promise<BookingTicket[]> {
  return ticketRequest<BookingTicket[]>(`/api/bookings/${id}/tickets`)
}

/**
 * Checks one ticket of the caller's published event in at the door (#248). The code travels in the
 * request body only, never in the URL (N5). Rejections surface as {@link ApiError}s the caller can
 * tell apart by `status` and `title`: 404 "Ticket Not Found" (unknown code or a code of another
 * event, deliberately indistinguishable) or "Event Not Found"; 409 "Ticket Already Checked In"
 * (the detail names the first check-in time), "Ticket Voided", "Check-in Window" (detail ends
 * "not open yet" or "has closed") or "Event Not Published"; 503 when event-service could not
 * verify the event - no ticket was changed then.
 */
export function checkInTicket(eventId: number, code: string): Promise<TicketCheckIn> {
  return ticketRequest<TicketCheckIn>(`/api/events/${eventId}/check-in`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ code }),
  })
}

/**
 * Ticket roster of one owned event with issued/checked-in/remaining counters (#251); rows carry no
 * ticket code. 404 answers for an unknown event and for an event of another organizer alike; 503
 * when event-service could not verify the event.
 */
export function fetchEventTickets(eventId: number): Promise<OrganizerTicketList> {
  return ticketRequest<OrganizerTicketList>(`/api/events/${eventId}/tickets`)
}
