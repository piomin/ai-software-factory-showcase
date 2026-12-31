import { afterAll, afterEach, describe, expect, it, vi } from 'vitest'

import {
  MISSING_TEXT,
  formatBookingStatus,
  formatEventDate,
  formatEventStatus,
  formatPln,
  formatTicketStatus,
  formatTimeOfDay,
} from './format'

function inTimeZone(zone: string): void {
  vi.stubEnv('TZ', zone)
}

describe('format', () => {
  afterEach(() => {
    inTimeZone('UTC')
  })

  afterAll(() => {
    vi.unstubAllEnvs()
  })

  describe('formatEventDate', () => {
    it('renders the date-only contract value as "Sun, 15 June 2025"', () => {
      expect(formatEventDate('2025-06-15')).toBe('Sun, 15 June 2025')
    })

    it.each(['Pacific/Kiritimati', 'America/Denver', 'Asia/Kolkata', 'UTC'])(
      'renders the same day in %s, never shifted by the local zone',
      (zone) => {
        inTimeZone(zone)
        expect(formatEventDate('2025-06-15')).toBe('Sun, 15 June 2025')
        expect(formatEventDate('2024-02-29')).toBe('Thu, 29 February 2024')
      },
    )

    it.each([
      [null],
      [undefined],
      [''],
      ['   '],
      ['15-06-2025'],
      ['2025-6-15'],
      ['2025-06-15T19:30:00'],
      ['2025-02-30'],
      ['2025-13-01'],
      ['2025-06-32'],
      ['2023-02-29'],
      ['not-a-date'],
    ])('falls back to the placeholder for %s', (value) => {
      expect(formatEventDate(value as string | null | undefined)).toBe(MISSING_TEXT)
    })
  })

  describe('formatTimeOfDay', () => {
    it.each([
      ['2026-06-15T19:30:00', '19:30'],
      ['2026-06-15T09:05:00', '09:05'],
      ['2026-06-15T00:00:00', '00:00'],
      ['2026-06-15 19:30:00', '19:30'],
      ['2026-06-15T23:59:59', '23:59'],
    ])('reads %s as %s', (value, expected) => {
      expect(formatTimeOfDay(value)).toBe(expected)
    })

    it('reads the wall clock in UTC, not in the local zone', () => {
      inTimeZone('Asia/Kolkata')
      expect(formatTimeOfDay('2026-06-15T19:30:00')).toBe('19:30')
      inTimeZone('America/Denver')
      expect(formatTimeOfDay('2026-06-15T19:30:00Z')).toBe('19:30')
    })

    it.each([[null], [undefined], [''], ['19:30'], ['2026-06-15'], ['2026-06-15T19:30:00+02:00'], ['garbage']])(
      'falls back to the placeholder for %s',
      (value) => {
        expect(formatTimeOfDay(value as string | null | undefined)).toBe(MISSING_TEXT)
      },
    )
  })

  describe('status labels', () => {
    it.each([
      ['DRAFT', 'Draft'],
      ['PUBLISHED', 'Published'],
      ['CANCELLED', 'Cancelled'],
      ['FINISHED', 'Finished'],
    ] as const)('renders event status %s as %s', (status, expected) => {
      expect(formatEventStatus(status)).toBe(expected)
    })

    it.each([
      ['PENDING_PAYMENT', 'Awaiting payment'],
      ['CONFIRMED', 'Confirmed'],
      ['CANCELLED', 'Cancelled'],
      ['EXPIRED', 'Expired'],
    ] as const)('renders booking status %s as %s', (status, expected) => {
      expect(formatBookingStatus(status)).toBe(expected)
    })

    it.each([
      ['VALID', 'Valid'],
      ['USED', 'Used'],
      ['VOID', 'Void'],
    ] as const)('renders ticket status %s as %s', (status, expected) => {
      expect(formatTicketStatus(status)).toBe(expected)
    })

    it('trims surrounding whitespace before looking a status up', () => {
      expect(formatEventStatus(' PUBLISHED ')).toBe('Published')
    })
  })

  describe('unknown and missing statuses', () => {
    it('de-enumifies a status the client does not know instead of crashing', () => {
      expect(formatEventStatus('ARCHIVED')).toBe('Archived')
      expect(formatBookingStatus('REFUNDED_PART')).toBe('Refunded part')
      expect(formatTicketStatus('SOME_NEW_STATE')).toBe('Some new state')
    })

    it.each([[null], [undefined], [''], ['   ']])('renders %s as the placeholder', (value) => {
      expect(formatEventStatus(value as string | null | undefined)).toBe(MISSING_TEXT)
      expect(formatBookingStatus(value as string | null | undefined)).toBe(MISSING_TEXT)
      expect(formatTicketStatus(value as string | null | undefined)).toBe(MISSING_TEXT)
    })
  })

  describe('formatPln', () => {
    it('renders a zero price as a real amount, never as blank or a dash (N8)', () => {
      expect(formatPln(0)).toBe('0,00\u00A0zł')
    })

    it('renders regular amounts with the pln formatter', () => {
      expect(formatPln(49.99)).toBe('49,99\u00A0zł')
      expect(formatPln(12345)).toBe('12\u00A0345,00\u00A0zł')
    })
  })
})
