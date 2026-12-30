/**
 * Expiry helpers for reservations (issue #219).
 *
 * The booking-service answers `expiresAt` as a UTC local date-time without any offset
 * (`LocalDateTime`, Assumption 7). Parsing that with `new Date(string)` would read it in the
 * browser's own zone and shift the countdown by that offset, so the parts are read with a
 * regular expression and re-assembled through `Date.UTC`, which never looks at the local zone.
 *
 * A trailing `Z` is tolerated because both spellings mean the same instant; anything else the
 * regular expression does not match (blank, garbage, a real offset such as `+02:00`) yields
 * `null` so the caller can fall back to showing the raw text instead of a wrong countdown.
 */
const UTC_DATE_TIME = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?(?:\.\d{1,9})?Z?$/

/** Epoch milliseconds of an offset-less UTC date-time, or `null` when it cannot be trusted. */
export function parseUtcDateTime(value: string | null | undefined): number | null {
  if (typeof value !== 'string' || value.trim() === '') {
    return null
  }
  const parts = UTC_DATE_TIME.exec(value.trim())
  if (parts === null) {
    return null
  }
  const year = Number(parts[1])
  const month = Number(parts[2])
  const day = Number(parts[3])
  const hour = Number(parts[4])
  const minute = Number(parts[5])
  const second = parts[6] === undefined ? 0 : Number(parts[6])
  if (month < 1 || month > 12 || hour > 23 || minute > 59 || second > 59) {
    return null
  }
  const epochMs = Date.UTC(year, month - 1, day, hour, minute, second)
  if (Number.isNaN(epochMs)) {
    return null
  }
  const check = new Date(epochMs)
  if (check.getUTCFullYear() !== year || check.getUTCMonth() !== month - 1 || check.getUTCDate() !== day) {
    return null
  }
  return epochMs
}

/** Milliseconds left until `expiryEpochMs`, never negative. */
export function remainingMs(expiryEpochMs: number, nowEpochMs: number): number {
  return Math.max(0, expiryEpochMs - nowEpochMs)
}

/** Remaining time as `mm:ss`, or `hh:mm:ss` once it is an hour or more. */
export function formatCountdown(ms: number): string {
  const totalSeconds = Math.floor(Math.max(0, ms) / 1000)
  const hours = Math.floor(totalSeconds / 3600)
  const minutes = Math.floor((totalSeconds % 3600) / 60)
  const seconds = totalSeconds % 60
  const mm = String(minutes).padStart(2, '0')
  const ss = String(seconds).padStart(2, '0')
  return hours > 0 ? `${String(hours).padStart(2, '0')}:${mm}:${ss}` : `${mm}:${ss}`
}
