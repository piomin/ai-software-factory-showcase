import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import BookingSummary from './BookingSummary.vue'
import type { Booking, SeatOnBooking } from '../api/bookings'

const normalize = (text: string) => text.replace(/\u00A0/g, ' ')

/** Raw component text: media queries cannot be evaluated in jsdom. */
const sources = import.meta.glob('./*.vue', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>

/** True when `first` comes before `second` in document order. */
function precedes(first: Element, second: Element): boolean {
  return (
    (first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING) ===
    Node.DOCUMENT_POSITION_FOLLOWING
  )
}

function booking(overrides: Partial<Booking> = {}): Booking {
  return {
    id: 42,
    eventId: 7,
    customerName: 'Ada Lovelace',
    customerId: 7,
    tickets: 2,
    status: 'PENDING_PAYMENT',
    amount: 100,
    expiresAt: '2025-07-20T10:15:00',
    ...overrides,
  }
}

function mountSummary(bookingValue: Booking) {
  return mount(BookingSummary, { props: { booking: bookingValue } })
}

describe('BookingSummary', () => {
  it('renders every booked seat as sector, row and number plus the total', () => {
    const wrapper = mountSummary(
      booking({
        seats: [
          { seatId: 101, sectorName: 'Standard', row: 'A', number: 1, price: 50 },
          { seatId: 102, sectorName: 'Standard', row: 'B', number: 4, price: 50 },
        ],
      }),
    )

    const seats = wrapper.findAll('.booking-seat').map((li) => normalize(li.text()))
    expect(seats).toHaveLength(2)
    expect(seats[0]).toContain('Standard')
    expect(seats[0]).toContain('Row A')
    expect(seats[0]).toContain('Seat 1')
    expect(seats[1]).toContain('Standard')
    expect(seats[1]).toContain('Row B')
    expect(seats[1]).toContain('Seat 4')
    expect(wrapper.text()).not.toContain('tickets')
    expect(normalize(wrapper.get('.booking-amount').text())).toContain('100,00 zł')
  })

  it('renders the reservation id, status and expiry of a pending booking', () => {
    const wrapper = mountSummary(booking({ seats: [{ seatId: 101, sectorName: 'VIP', row: 'A', number: 3, price: 100 }] }))

    expect(wrapper.get('.booking-id').text()).toBe('42')
    expect(wrapper.get('.booking-status').text()).toBe('PENDING_PAYMENT')
    expect(wrapper.get('.booking-expires').text()).toBe('2025-07-20T10:15:00')
  })

  it('shows a cancelled status verbatim as returned by the API', () => {
    const wrapper = mountSummary(booking({ status: 'CANCELLED', expiresAt: null, seats: [] }))

    expect(wrapper.get('.booking-status').text()).toBe('CANCELLED')
    expect(wrapper.get('.booking-expires').text()).toBe('-')
  })

  it('falls back to the ticket count for a legacy booking without seats', () => {
    const wrapper = mountSummary(booking({ tickets: 2, seats: undefined }))

    expect(wrapper.findAll('.booking-seat')).toHaveLength(0)
    expect(wrapper.find('.booking-seats').exists()).toBe(false)
    expect(wrapper.text()).toContain('2 tickets')
    expect(normalize(wrapper.get('.booking-amount').text())).toContain('100,00 zł')
  })

  it('falls back to the ticket count when the API returns an empty seat list', () => {
    const wrapper = mountSummary(booking({ tickets: 1, seats: [] }))

    expect(wrapper.findAll('.booking-seat')).toHaveLength(0)
    expect(wrapper.get('.booking-tickets').text()).toBe('1 ticket')
  })

  describe('selection mode (issue #296)', () => {
    function mountSelection(
      seats: SeatOnBooking[],
      total: number,
      props: Record<string, unknown> = {},
      slots: Record<string, string> = {},
    ) {
      return mount(BookingSummary, {
        props: { selection: { seats, total }, ...props },
        slots: {
          'seat-actions': '<button type="button" class="remove-seat">Remove seat</button>',
          'below-seats': '<button type="button" class="clear-all">Clear all</button>',
          actions: '<button type="button" class="reserve">Reserve seats</button>',
          ...slots,
        },
      })
    }

    const chosen: SeatOnBooking[] = [
      { seatId: 101, sectorName: 'Standard', row: 'A', number: 1, price: 50 },
      { seatId: 201, sectorName: 'VIP', row: 'A', number: 1, price: 129.99 },
    ]

    it('lists each chosen seat with its own price and the running total', () => {
      const wrapper = mountSelection(chosen, 179.99)

      expect(normalize(wrapper.get('.selection-count').text())).toBe('2 seats selected')
      const lines = wrapper.findAll('.selected-seat').map((li) => normalize(li.text()))
      expect(lines).toHaveLength(2)
      expect(lines[0]).toContain('Standard')
      expect(lines[0]).toContain('Row A')
      expect(lines[0]).toContain('Seat 1')
      expect(lines[0]).toContain('50,00 zł')
      expect(lines[1]).toContain('VIP')
      expect(lines[1]).toContain('129,99 zł')
      expect(normalize(wrapper.get('.total').text())).toContain('179,99 zł')
      expect(wrapper.find('.summary-empty').exists()).toBe(false)
    })

    it('says "1 seat selected" for a single choice instead of the plural', () => {
      const wrapper = mountSelection([chosen[0] as SeatOnBooking], 50)

      expect(normalize(wrapper.get('.selection-count').text())).toBe('1 seat selected')
    })

    it('shows the default empty hint, or the one the screen passes, while nothing is chosen', () => {
      const plain = mountSelection([], 0)
      expect(plain.findAll('.selected-seat')).toHaveLength(0)
      expect(plain.get('.summary-empty').text()).toBe('Select seats on the map')
      expect(normalize(plain.get('.total').text())).toContain('0,00 zł')

      const custom = mountSelection([], 0, { emptyText: 'Pick the seats you want' })
      expect(custom.get('.summary-empty').text()).toBe('Pick the seats you want')
    })

    it('renders the caller\'s controls: one per line, below the list and below the total', () => {
      const wrapper = mountSelection(chosen, 179.99)

      const panel = wrapper.get('.summary-panel')
      expect(panel.findAll('.selected-seat .remove-seat')).toHaveLength(2)
      expect(panel.element.querySelector('.summary-extra .clear-all')).not.toBeNull()
      expect(panel.element.querySelector('.total ~ .reserve')).not.toBeNull()
      // The list comes before the total, the total before the reserve button.
      expect(
        precedes(wrapper.get('.booking-seats').element, wrapper.get('.total').element),
      ).toBe(true)
    })

    it('marks the panel collapsed when the phone bar is closed, and the CSS hides only the list', () => {
      const collapsed = mountSelection(chosen, 179.99, { expanded: false })
      expect(collapsed.get('.summary-panel').classes()).toContain('is-collapsed')
      expect(collapsed.find('.selection-count').exists()).toBe(true)
      expect(collapsed.find('.total').exists()).toBe(true)

      const open = mountSelection(chosen, 179.99, { expanded: true })
      expect(open.get('.summary-panel').classes()).not.toContain('is-collapsed')

      // jsdom cannot apply media queries, so the collapse rule itself is asserted on the source.
      // Named by its query: the component also carries a reduced-motion block (#313).
      const collapse =
        sources['./BookingSummary.vue']?.match(/@media\s*\(max-width: 30rem\)\s*\{[\s\S]*?\n\}/u)?.[0] ??
        ''
      expect(collapse).toContain('(max-width: 30rem)')
      expect(collapse).toMatch(/\.is-collapsed\s+\.booking-seats/u)
      expect(collapse).toMatch(/\.summary-empty/u)
      expect(collapse).toMatch(/\.summary-extra/u)
    })

    it('renders no selection markup at all while only a placed booking is given', () => {
      const wrapper = mountSummary(booking({ seats: [chosen[0] as SeatOnBooking] }))

      expect(wrapper.find('.summary-panel').exists()).toBe(false)
      expect(wrapper.find('.selection-count').exists()).toBe(false)
      expect(wrapper.find('.total').exists()).toBe(false)
      expect(wrapper.classes()).toContain('booking-summary')
    })
  })
})
