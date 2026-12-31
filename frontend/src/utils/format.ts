/**
 * Shared date, price and status formatters (#263, req 1.5 of #260): the single place that turns
 * API values into user-facing text, so no screen ever renders an enum name or an ISO date.
 *
 * Pure functions over strings and numbers only - no component, no reactive state, no network.
 * Nothing here throws: missing, malformed or unknown values degrade to readable text instead of
 * a crash or a raw enum leaking to the UI.
 *
 * Dates are never parsed with `new Date(string)`, because that would read them in the browser's
 * own zone and could shift a day (`utcTime.ts` documents the same trap for date-times). The
 * public catalogue returns the event day as a date-only `YYYY-MM-DD` string (Assumption 4 of
 * #260); its parts are read with a regular expression and re-assembled on the UTC calendar.
 */
import type { BookingStatus } from '../api/bookings'
import type { EventStatus } from '../api/events'
import type { TicketStatus } from '../api/tickets'

import { formatPln } from './formatPrice'
import { parseUtcDateTime } from './utcTime'

/** Screens import every formatter from this module; prices stay implemented in `formatPrice.ts`. */
export { formatPln }

/** Rendered when a value is missing or malformed, matching the placeholder the screens use. */
export const MISSING_TEXT = '-'

const DATE_ONLY = /^(\d{4})-(\d{2})-(\d{2})$/

const EVENT_DATE_FORMAT = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'UTC',
  weekday: 'short',
  day: 'numeric',
  month: 'long',
  year: 'numeric',
})

/**
 * Event day as "Sun, 15 June 2025", or {@link MISSING_TEXT} for missing input, a malformed or
 * impossible calendar date (2025-02-30), and date-times - the public contract is date-only.
 */
export function formatEventDate(dateOnly: string | null | undefined): string {
  const parts = typeof dateOnly === 'string' ? DATE_ONLY.exec(dateOnly.trim()) : null
  if (parts === null) {
    return MISSING_TEXT
  }
  const year = Number(parts[1])
  const month = Number(parts[2])
  const day = Number(parts[3])
  if (month < 1 || month > 12 || day < 1 || day > 31) {
    return MISSING_TEXT
  }
  // setUTCFullYear avoids the 1900 window Date.UTC applies to two-digit years.
  const date = new Date(0)
  date.setUTCFullYear(year, month - 1, day)
  date.setUTCHours(0, 0, 0, 0)
  if (
    date.getUTCFullYear() !== year ||
    date.getUTCMonth() !== month - 1 ||
    date.getUTCDate() !== day
  ) {
    return MISSING_TEXT
  }
  return EVENT_DATE_FORMAT.format(date)
}

/**
 * Wall-clock time of an ISO date-time as `HH:mm`, e.g. the ticket start `2026-06-15T19:30:00`
 * becomes "19:30". The clock is read through {@link parseUtcDateTime}, so the browser's zone
 * never shifts it and anything with a real offset or unparseable input yields
 * {@link MISSING_TEXT} instead of a guessed time.
 */
export function formatTimeOfDay(isoDateTime: string | null | undefined): string {
  const epochMs = parseUtcDateTime(isoDateTime)
  if (epochMs === null) {
    return MISSING_TEXT
  }
  const date = new Date(epochMs)
  const hours = String(date.getUTCHours()).padStart(2, '0')
  const minutes = String(date.getUTCMinutes()).padStart(2, '0')
  return `${hours}:${minutes}`
}

const EVENT_STATUS_LABELS: Record<EventStatus, string> = {
  DRAFT: 'Draft',
  PUBLISHED: 'Published',
  CANCELLED: 'Cancelled',
  FINISHED: 'Finished',
}

const BOOKING_STATUS_LABELS: Record<BookingStatus, string> = {
  PENDING_PAYMENT: 'Awaiting payment',
  CONFIRMED: 'Confirmed',
  CANCELLED: 'Cancelled',
  EXPIRED: 'Expired',
}

const TICKET_STATUS_LABELS: Record<TicketStatus, string> = {
  VALID: 'Valid',
  USED: 'Used',
  VOID: 'Void',
}

/** `string & {}` keeps the literal union's auto-completion while letting server surprises through. */
type LooseEnum<T extends string> = T | (string & {})

/** Event state in words; a status the client does not know is still readable, never `undefined`. */
export function formatEventStatus(status: LooseEnum<EventStatus> | null | undefined): string {
  return statusLabelOf(EVENT_STATUS_LABELS, status)
}

/** Reservation state in words, with `PENDING_PAYMENT` rendered as "Awaiting payment". */
export function formatBookingStatus(status: LooseEnum<BookingStatus> | null | undefined): string {
  return statusLabelOf(BOOKING_STATUS_LABELS, status)
}

/** Ticket state in words ("Valid", "Used", "Void"); the labels are text, never colour only. */
export function formatTicketStatus(status: LooseEnum<TicketStatus> | null | undefined): string {
  return statusLabelOf(TICKET_STATUS_LABELS, status)
}

function statusLabelOf(labels: Record<string, string>, status: string | null | undefined): string {
  const raw = typeof status === 'string' ? status.trim() : ''
  if (raw === '') {
    return MISSING_TEXT
  }
  const known = Object.prototype.hasOwnProperty.call(labels, raw) ? labels[raw] : undefined
  return known ?? sentenceCase(raw)
}

/** De-enum fallback: "SOME_NEW_STATE" reads as "Some new state" instead of crashing. */
function sentenceCase(value: string): string {
  const words = value.toLowerCase().replace(/_/g, ' ').replace(/\s+/g, ' ').trim()
  if (words === '') {
    return MISSING_TEXT
  }
  return words.charAt(0).toUpperCase() + words.slice(1)
}
