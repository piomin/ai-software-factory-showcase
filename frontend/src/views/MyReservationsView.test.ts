import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

import MyReservationsView from './MyReservationsView.vue'
import { router, setupUnauthorizedRedirect } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { Booking, BookingStatus } from '../api/bookings'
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

/** A status the client has never seen must degrade to words, never leak the raw enum (N8). */
const refunded: Booking = {
  id: 45,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 1,
  status: 'REFUNDED' as BookingStatus,
  amount: 99.99,
  expiresAt: null,
}

/** A booking whose status is missing entirely must still render a usable stub (N8). */
const statusless: Booking = {
  id: 46,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 1,
  status: undefined as unknown as BookingStatus,
  amount: 50,
  expiresAt: null,
}

/** A free booking must render `0,00 zl` and not collapse the stub (N8). */
const free: Booking = {
  id: 47,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 1,
  status: 'CONFIRMED',
  amount: 0,
  expiresAt: null,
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

  it('shows the availability message with a retry button when the list cannot be loaded', async () => {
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

    expect(wrapper.get('.load-error-message').text()).toBe('Your reservations are temporarily unavailable, please try again later')
    expect(wrapper.get('.retry-button').text()).toBe('Try again')
    expect(wrapper.find('.booking-row').exists()).toBe(false)
    expect(wrapper.find('.empty').exists()).toBe(false)
  })

  it('re-fetches when Try again is clicked after a failed load', async () => {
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
    expect(wrapper.find('[role="alert"]').exists()).toBe(true)

    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [oldest] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })
    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.findAll('.booking-row')).toHaveLength(1)
    expect(wrapper.get('.booking-row .next-action').text()).toBe('Open tickets')
  })

  it('still offers Try again when the retry runs into the same failure', async () => {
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

    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe(
      'Your reservations are temporarily unavailable, please try again later',
    )
    expect(wrapper.get('.retry-button').text()).toBe('Try again')
  })

  it('shows the loading skeleton while the reservations are being fetched', async () => {
    await signInAtMyReservations()
    vi.spyOn(globalThis, 'fetch').mockImplementation(() => new Promise<Response>(() => undefined))

    const wrapper = mountView()
    await wrapper.vm.$nextTick()

    expect(wrapper.find('.loading-skeleton').exists()).toBe(true)
    expect(wrapper.find('.booking-row').exists()).toBe(false)
    expect(wrapper.find('.empty').exists()).toBe(false)
  })

  it('renders a View stub for a status the client does not know, without leaking the raw enum', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [refunded] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    const row = wrapper.get('.booking-row')
    expect(row.find('[data-testid="ticket-stub"]').exists()).toBe(true)
    expect(row.find('.status').text()).toBe('Refunded')
    const action = row.get('.next-action')
    expect(action.text()).toBe('View')
    expect(action.classes()).toContain('view-link')
    expect(action.attributes('href')).toBe('/my-reservations/45')
    expect(wrapper.text()).not.toMatch(/REFUNDED|PENDING_PAYMENT|CONFIRMED|CANCELLED|EXPIRED/)
  })

  it('renders a View stub when the status is missing entirely', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [statusless] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    const row = wrapper.get('.booking-row')
    expect(row.find('[data-testid="ticket-stub"]').exists()).toBe(true)
    expect(row.find('.status').text()).toBe('-')
    const action = row.get('.next-action')
    expect(action.text()).toBe('View')
    expect(action.attributes('href')).toBe('/my-reservations/46')
    expect(wrapper.text()).not.toMatch(/undefined|PENDING_PAYMENT/)
  })

  it('formats a zero amount and keeps the stub intact', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [free] },
      [`GET ${EVENTS_PATH}`]: { status: 200, body: events },
    })

    const wrapper = mountView()
    await flushPromises()

    const row = wrapper.get('.booking-row')
    expect(normalize(row.find('.booking-amount').text() ?? '')).toBe('0,00 zł')
    expect(row.find('[data-testid="ticket-stub"]').exists()).toBe(true)
    expect(row.find('.status').text()).toBe('Confirmed')
  })

  it('renders a very long event name inside the stub', async () => {
    await signInAtMyReservations()
    const longName = 'An Extremely Long Festival Name That Should Never Break The Ticket Stub Layout At All'
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [{ ...oldest, eventId: 9 }] },
      [`GET ${EVENTS_PATH}`]: {
        status: 200,
        body: [{ ...(events[0] as Event), id: 9, name: longName }],
      },
    })

    const wrapper = mountView()
    await flushPromises()

    const row = wrapper.get('.booking-row')
    expect(row.find('.event-name').text()).toBe(longName)
    expect(row.find('[data-testid="event-poster"]').exists()).toBe(true)
    expect(row.find('.next-action').exists()).toBe(true)
  })

  it('renders a fallback stub when the whole event lookup request fails', async () => {
    await signInAtMyReservations()
    mockEndpoints({
      [`GET ${BOOKINGS_PATH}`]: { status: 200, body: [oldest] },
      [`GET ${EVENTS_PATH}`]: { status: 503, body: { title: 'Service Unavailable', status: 503 } },
    })

    const wrapper = mountView()
    await flushPromises()

    const row = wrapper.get('.booking-row')
    expect(row.find('.event-name').text()).toBe('Event #3')
    expect(row.find('.booking-date').text()).toBe('-')
    expect(row.find('[data-testid="ticket-stub"]').exists()).toBe(true)
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  })
})
