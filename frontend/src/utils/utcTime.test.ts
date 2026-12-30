import { afterAll, afterEach, describe, expect, it, vi } from 'vitest'

import { formatCountdown, parseUtcDateTime, remainingMs } from './utcTime'

function inTimeZone(zone: string): void {
  vi.stubEnv('TZ', zone)
}

describe('utcTime', () => {
  afterEach(() => {
    inTimeZone('UTC')
  })

  afterAll(() => {
    vi.unstubAllEnvs()
  })

  it.each(['Pacific/Kiritimati', 'America/Denver', 'UTC'])(
    'reads the offset-less expiry as UTC in %s, never in the local zone',
    (zone) => {
      inTimeZone(zone)
      expect(parseUtcDateTime('2025-07-20T10:15:00')).toBe(Date.UTC(2025, 6, 20, 10, 15, 0))
    },
  )

  it('reads a date whose zone would shift it by half an hour', () => {
    inTimeZone('Asia/Kolkata')
    expect(parseUtcDateTime('2025-07-20T10:15:00')).toBe(1753006500000)
    expect(new Date(1753006500000).getTime() > new Date('2025-07-20T10:15:00').getTime()).toBe(true)
  })

  it('accepts a trailing Z, a missing second and fractional seconds', () => {
    const expected = Date.UTC(2025, 6, 20, 10, 15, 0)
    expect(parseUtcDateTime('2025-07-20T10:15Z')).toBe(expected)
    expect(parseUtcDateTime('2025-07-20T10:15:00.000')).toBe(expected)
    expect(parseUtcDateTime('2025-07-20T10:15:00.123456789Z')).toBe(expected)
    expect(parseUtcDateTime('2025-07-20 10:15:00')).toBe(expected)
  })

  it('ignores the milliseconds the format may carry', () => {
    expect(parseUtcDateTime('2025-07-20T10:15:00.999')).toBe(Date.UTC(2025, 6, 20, 10, 15, 0))
  })

  it('returns null instead of a wrong instant for blank, unknown or offset-carrying text', () => {
    expect(parseUtcDateTime(null)).toBeNull()
    expect(parseUtcDateTime(undefined)).toBeNull()
    expect(parseUtcDateTime('')).toBeNull()
    expect(parseUtcDateTime('   ')).toBeNull()
    expect(parseUtcDateTime('later')).toBeNull()
    expect(parseUtcDateTime('15/07/2025 10:15')).toBeNull()
    expect(parseUtcDateTime('2025-07-20T10:15:00+02:00')).toBeNull()
    expect(parseUtcDateTime('Z2025-07-20T10:15:00')).toBeNull()
  })

  it('rejects out-of-range and impossible dates rather than rolling them over', () => {
    expect(parseUtcDateTime('2025-13-01T10:15:00')).toBeNull()
    expect(parseUtcDateTime('2025-02-30T10:15:00')).toBeNull()
    expect(parseUtcDateTime('2025-07-20T24:15:00')).toBeNull()
    expect(parseUtcDateTime('2025-07-20T10:60:00')).toBeNull()
    expect(parseUtcDateTime('2025-07-20T10:15:60')).toBeNull()
  })

  it('counts the remaining time down to zero but never below', () => {
    const expiry = Date.UTC(2025, 6, 20, 10, 15, 0)
    expect(remainingMs(expiry, expiry - 90_000)).toBe(90_000)
    expect(remainingMs(expiry, expiry)).toBe(0)
    expect(remainingMs(expiry, expiry + 90_000)).toBe(0)
  })

  it('formats the remaining time as mm:ss below an hour and hh:mm:ss above', () => {
    expect(formatCountdown(0)).toBe('00:00')
    expect(formatCountdown(9_000)).toBe('00:09')
    expect(formatCountdown(59_000)).toBe('00:59')
    expect(formatCountdown(61_000)).toBe('01:01')
    expect(formatCountdown(10 * 60_000 + 5_000)).toBe('10:05')
    expect(formatCountdown(3_600_000 + 61_000)).toBe('01:01:01')
    expect(formatCountdown(25 * 3_600_000)).toBe('25:00:00')
    expect(formatCountdown(-1)).toBe('00:00')
  })
})
