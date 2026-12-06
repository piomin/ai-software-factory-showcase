import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import BookingSummary from './BookingSummary.vue'
import type { Booking } from '../api/bookings'

const normalize = (text: string) => text.replace(/\u00A0/g, ' ')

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
})
