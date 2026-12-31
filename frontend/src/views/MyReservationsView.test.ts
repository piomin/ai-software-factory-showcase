import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

import MyReservationsView from './MyReservationsView.vue'
import { router, setupUnauthorizedRedirect } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { Booking } from '../api/bookings'
import type { Event } from '../api/events'

const TOKEN_KEY = 'auth.token'
const BOOKINGS_PATH = '/api/bookings'
const EVENTS_PATH = '/api/events'

const newest: Booking = {
  id: 42,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 3,
  status: 'PENDING_PAYMENT',
  amount: 389.97,
  expiresAt: '2025-07-20T10:15:00',
}

const oldest: Booking = {
  id: 41,
  eventId: 3,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 2,
  status: 'CONFIRMED',
  amount: 250,
  expiresAt: null,
}

const cancelled: Booking = {
  id: 44,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 1,
  status: 'CANCELLED',
  amount: 129.99,
  expiresAt: null,
}

const seated: Booking = {
  id: 43,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 2,
  status: 'CONFIRMED',
  amount: 259.98,
  expiresAt: null,
  seats: [
    { seatId: 11, sectorName: 'Parterre', row: 'A', number: 5, price: 129.99 },
    { seatId: 12, sectorName: 'Balkon', row: 'B', number: 8, price: 129.99 },
  ],
}

const events: Event[] = [
  {
    id: 7,
    name: 'Jazz Evening',
    venue: 'Blue Note Club',
    city: 'Warsaw',
    description: 'Doors open at 19:00.',
    date: '2025-07-20',
    status: 'PUBLISHED',
    availableTickets: 200,
    price: 129.99,
  },
]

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

async function signInAtMyReservations(): Promise<void> {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-signed-in')
  resetAuth()
  setupUnauthorizedRedirect()
  await router.replace('/my-reservations')
}

function mountView() {
  return mount(MyReservationsView, { global: { plugins: [router] } })
}

const normalize = (text: string) => text.replace(/\u00A0/g, ' ')

describe('MyReservationsView', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    setupUnauthorizedRedirect()
    await router.replace('/')
  })

  it('renders ticket stubs with event, day, ticket count, amount and status in the API order', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [newest, oldest] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    const rows = wrapper.findAll('.booking-row')
    expect(rows).toHaveLength(2)
    expect(rows[0]?.find('[data-testid="ticket-stub"]').exists()).toBe(true)
    expect(rows[0]?.find('[data-testid="event-poster"]').attributes('data-size')).toBe('thumbnail')
    expect(rows[0]?.find('.event-name').text()).toBe('Jazz Evening')
    expect(rows[0]?.find('.booking-date').text()).toBe('Sun, 20 July 2025')
    expect(rows[0]?.find('.tickets').text()).toBe('3')
    expect(normalize(rows[0]?.find('.booking-amount').text() ?? '')).toBe('389,97 zł')
    expect(rows[0]?.find('.status').text()).toBe('Awaiting payment')
    expect(rows[1]?.find('.tickets').text()).toBe('2')
    expect(normalize(rows[1]?.find('.booking-amount').text() ?? '')).toBe('250,00 zł')
    expect(rows[1]?.find('.status').text()).toBe('Confirmed')
    expect(rows[1]?.find('.booking-date').text()).toBe('-')
  })

  it('lists the booked seats of a seat-based reservation instead of the ticket count', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [seated, oldest] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    const rows = wrapper.findAll('.booking-row')
    const seatLines = rows[0]?.findAll('.booking-seat')
    expect(seatLines?.map((seat) => seat.text())).toEqual([
      'Parterre, Row A, Seat 5',
      'Balkon, Row B, Seat 8',
    ])
    expect(rows[1]?.findAll('.booking-seat')).toHaveLength(0)
    expect(rows[1]?.find('.tickets').text()).toBe('2')
    expect(rows[0]?.find('.next-action').exists()).toBe(true)
  })

  it('keeps the ticket count and renders no seat text for a legacy reservation without seats', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [newest] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    const tickets = wrapper.get('.booking-row .tickets')
    expect(tickets.text()).toBe('3')
    expect(tickets.find('.booking-seat').exists()).toBe(false)
    expect(tickets.text()).not.toMatch(/Seat|Row/)
  })

  it('offers pay as the next action of an unpaid reservation (req 7.6)', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [newest] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    const action = wrapper.get('.booking-row .next-action')
    expect(action.text()).toBe('Pay')
    expect(action.classes()).toContain('pay-link')
    expect(action.attributes('href')).toBe('/my-reservations/42')
  })

  it('offers open tickets as the next action of a confirmed reservation', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [oldest] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    const action = wrapper.get('.booking-row .next-action')
    expect(action.text()).toBe('Open tickets')
    expect(action.classes()).toContain('tickets-link')
    expect(action.attributes('href')).toBe('/my-reservations/41/tickets')
  })

  it('offers only a view action for a cancelled reservation', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [cancelled] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    const action = wrapper.get('.booking-row .next-action')
    expect(action.text()).toBe('View')
    expect(action.attributes('href')).toBe('/my-reservations/44')
    expect(wrapper.find('.pay-link').exists()).toBe(false)
    expect(wrapper.find('.tickets-link').exists()).toBe(false)
  })

  it('offers the tickets action only on confirmed reservations', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [newest, oldest] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    const rows = wrapper.findAll('.booking-row')
    expect(rows[0]?.find('.tickets-link').exists()).toBe(false)
    expect(rows[1]?.get('.tickets-link').attributes('href')).toBe('/my-reservations/41/tickets')
  })

  it('falls back to the event id when the event cannot be resolved', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [oldest] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.get('.booking-row .event-name').text()).toBe('Event #3')
    expect(wrapper.find('.load-error').exists()).toBe(false)
  })

  it('shows the empty state when the customer has no reservations', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.get('.empty').text()).toBe('You have no reservations yet.')
    expect(wrapper.find('.booking-row').exists()).toBe(false)
  })

  it('shows the availability message when the list cannot be loaded', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: {
        status: 503,
        body: { title: 'Service Unavailable', detail: 'booking-service is down', status: 503 },
      },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.get('.load-error').text()).toBe('Your reservations are temporarily unavailable, please try again later')
    expect(wrapper.find('.booking-row').exists()).toBe(false)
    expect(wrapper.find('.empty').exists()).toBe(false)
  })
})
