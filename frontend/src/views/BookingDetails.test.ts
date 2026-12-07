import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

import BookingDetails from './BookingDetails.vue'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { Booking } from '../api/bookings'
import type { Event } from '../api/events'

const TOKEN_KEY = 'auth.token'
const BOOKING_PATH = '/api/bookings/42'
const EVENT_PATH = '/api/events/7'

const booking: Booking = {
  id: 42,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 3,
  status: 'PENDING_PAYMENT',
  amount: 389.97,
  expiresAt: '2025-07-20T10:15:00',
}

const event: Event = {
  id: 7,
  name: 'Jazz Evening',
  venue: 'Blue Note Club',
  city: 'Warsaw',
  description: 'Doors open at 19:00.',
  date: '2025-07-20',
  status: 'PUBLISHED',
  availableTickets: 200,
  price: 129.99,
}

interface Reply {
  status: number
  body?: unknown
}

function asResponse(status: number, body?: unknown): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => {
      if (body === undefined) {
        throw new SyntaxError('Unexpected end of JSON input')
      }
      return body
    },
  } as Response
}

/** Stubs `fetch` per `<METHOD> <path>`; anything unexpected answers 404 so mistakes stay visible. */
function mockEndpoints(replies: Record<string, Reply>): void {
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const key = `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`
    const reply = replies[key] ?? { status: 404, body: { title: 'Not Found', detail: `Unexpected call ${key}` } }
    return asResponse(reply.status, reply.body)
  })
}

async function signInAtDetails(): Promise<void> {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-signed-in')
  resetAuth()
  await router.replace('/my-reservations/42')
}

function mountDetails() {
  return mount(BookingDetails, { global: { plugins: [router] } })
}

const normalize = (text: string) => text.replace(/\u00A0/g, ' ')

describe('BookingDetails', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    await router.replace('/')
  })

  it('renders the single reservation returned by the API', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.booking-id').text()).toBe('42')
    expect(wrapper.get('.event-name').text()).toBe('Jazz Evening')
    expect(wrapper.get('.booking-tickets').text()).toBe('3')
    expect(wrapper.get('.booking-status').text()).toBe('PENDING_PAYMENT')
    expect(normalize(wrapper.get('.booking-amount').text())).toBe('389,97 zł')
    expect(wrapper.get('.booking-expires').text()).toBe('2025-07-20T10:15:00')
  })

  it('shows every booked seat as sector, row and number', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: {
        status: 200,
        body: {
          ...booking,
          tickets: 2,
          amount: 259.98,
          seats: [
            { seatId: 11, sectorName: 'Parter', row: 'A', number: 3, price: 129.99 },
            { seatId: 12, sectorName: 'Balkon', row: 'B', number: 7, price: 129.99 },
          ],
        },
      },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    const seats = wrapper.findAll('.booking-seat')
    expect(seats).toHaveLength(2)
    expect(seats[0].text()).toContain('Parter')
    expect(seats[0].text()).toContain('Row A')
    expect(seats[0].text()).toContain('Seat 3')
    expect(seats[1].text()).toContain('Balkon')
    expect(seats[1].text()).toContain('Row B')
    expect(seats[1].text()).toContain('Seat 7')
    expect(normalize(wrapper.get('.booking-amount').text())).toBe('259,98 zł')
    expect(wrapper.find('.booking-tickets').exists()).toBe(false)
  })

  it('keeps the tickets line and renders no seats for a booking created before seat selection', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.booking-tickets').text()).toBe('3')
    expect(wrapper.findAll('.booking-seat')).toHaveLength(0)
    expect(wrapper.find('.booking-seats').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('Seats')
  })

  it('renders no empty seat list when a booking carries an empty seats array', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: { ...booking, seats: [] } },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.booking-tickets').text()).toBe('3')
    expect(wrapper.find('.booking-seats').exists()).toBe(false)
  })

  it('shows a not-found message when the booking belongs to another customer (404)', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: {
        status: 404,
        body: { title: 'Not Found', detail: 'No reservation with id 42', status: 404 },
      },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.load-error').text()).toBe("We couldn't find that reservation")
    expect(wrapper.find('.reservation-details').exists()).toBe(false)
  })

  it('shows the same not-found message for a 401, so the id stays unmentioned', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: {
        status: 401,
        body: { title: 'Unauthorized', detail: 'Token expired', status: 401 },
      },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.load-error').text()).toBe("We couldn't find that reservation")
    expect(wrapper.find('.reservation-details').exists()).toBe(false)
  })

  it('shows the availability message when the booking-service is unreachable', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: {
        status: 503,
        body: { title: 'Service Unavailable', detail: 'booking-service is down', status: 503 },
      },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.load-error').text()).toBe('Reservation details are temporarily unavailable, please try again later')
  })

  it('falls back to the event id when the event cannot be resolved', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: {
        status: 404,
        body: { title: 'Not Found', detail: 'No event with id 7', status: 404 },
      },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.event-name').text()).toBe('Event #7')
    expect(wrapper.find('.load-error').exists()).toBe(false)
  })
})
