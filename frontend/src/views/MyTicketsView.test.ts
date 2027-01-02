import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import MyTicketsView from './MyTicketsView.vue'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { BookingTicket } from '../api/tickets'

const { ticketQrSvg } = vi.hoisted(() => ({ ticketQrSvg: vi.fn<(code: string, size?: number) => string>() }))

vi.mock('../utils/ticketQr', () => ({ ticketQrSvg }))

const TOKEN_KEY = 'auth.token'
const TICKETS_PATH = '/api/bookings/42/tickets'
const NOT_FOUND_MESSAGE = 'We couldn\'t find those tickets'
const UNAVAILABLE_MESSAGE = 'Tickets are temporarily unavailable'

const VALID_CODE = 'TKT-9f2c-4a71'
const USED_CODE = 'TKT-1111-2222'
const VOID_CODE = 'TKT-3333-4444'

function ticket(overrides: Partial<BookingTicket> = {}): BookingTicket {
  return {
    code: VALID_CODE,
    status: 'VALID',
    seat: 'Parter A 3',
    event: {
      id: 7,
      name: 'Jazz Evening',
      venue: 'Blue Note Club',
      city: 'Warsaw',
      date: '2026-06-15',
      startsAt: '19:30:00',
    },
    ...overrides,
  }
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

/**
 * Stubs `fetch` per `<METHOD> <path>`; anything unexpected answers 404. A list of replies is consumed
 * call by call (the last one repeats) so a retry can answer differently than the failed load.
 */
function mockEndpoints(replies: Record<string, Reply | Reply[]>): void {
  const queues = new Map<string, Reply[]>()
  for (const [key, value] of Object.entries(replies)) {
    queues.set(key, Array.isArray(value) ? [...value] : [value])
  }
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const key = `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`
    const queue = queues.get(key)
    const reply = queue !== undefined && queue.length > 1 ? queue.shift() : queue?.[0]
    return asResponse(reply?.status ?? 404, reply?.body)
  })
}

function requestedCalls(): string[] {
  return vi.mocked(globalThis.fetch).mock.calls.map(
    (call) => `${(call[1]?.method ?? 'GET').toUpperCase()} ${String(call[0])}`,
  )
}

const mounted: VueWrapper[] = []

async function signInAtTickets(): Promise<void> {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-signed-in')
  resetAuth()
  await router.replace('/my-reservations/42/tickets')
}

function mountTickets(): VueWrapper {
  const wrapper = mount(MyTicketsView, { global: { plugins: [router] } })
  mounted.push(wrapper)
  return wrapper
}

async function mountLoaded(body: unknown): Promise<VueWrapper> {
  await signInAtTickets()
  mockEndpoints({ [`GET ${TICKETS_PATH}`]: { status: 200, body } })
  const wrapper = mountTickets()
  await flushPromises()
  return wrapper
}

/** Edge in CSS pixels the screen asked `ticketQrSvg` for; undefined when it never rendered one. */
function requestedQrSize(): number {
  return Number(ticketQrSvg.mock.calls[0]?.[1])
}

describe('MyTicketsView', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    ticketQrSvg.mockClear()
    ticketQrSvg.mockImplementation(
      (code: string) => `<svg class="ticket-qr-svg" data-qr-source="${code}"></svg>`,
    )
    sessionStorage.clear()
    resetAuth()
    void router.replace('/')
  })

  afterEach(() => {
    for (const wrapper of mounted.splice(0)) {
      wrapper.unmount()
    }
  })

  it('shows the loading state until the tickets arrive', async () => {
    await signInAtTickets()
    mockEndpoints({})
    const wrapper = mountTickets()

    expect(wrapper.get('.loading').text()).toBe('Loading tickets...')

    await flushPromises()
    expect(wrapper.find('.loading').exists()).toBe(false)
  })

  it('renders a VALID ticket as a paper ticket with a QR from the code only', async () => {
    const wrapper = await mountLoaded([ticket()])

    const card = wrapper.get('.ticket-card')
    expect(card.attributes('data-status')).toBe('valid')
    expect(card.find('[data-testid="event-poster"]').exists()).toBe(true)
    expect(card.get('.ticket-event-name').text()).toBe('Jazz Evening')
    expect(card.get('.ticket-venue').text()).toBe('Blue Note Club')
    expect(card.get('.ticket-city').text()).toBe('Warsaw')
    expect(card.get('.ticket-when').text()).toBe('Mon, 15 June 2026 · 19:30')
    expect(card.get('.ticket-status').text()).toBe('Valid')
    expect(wrapper.find('[data-testid="ticket-cancel-stamp"]').exists()).toBe(false)

    // Seat and QR share the tear-off stub (req 8.1 of #260).
    const coupon = card.get('[data-testid="ticket-stub-coupon"]')
    expect(coupon.get('.seat-value').text()).toBe('Parter A 3')
    const qr = coupon.get('[data-testid="ticket-qr"]')
    expect(qr.find('svg').exists()).toBe(true)
    expect(qr.html()).toContain(`data-qr-source="${VALID_CODE}"`)
    expect(ticketQrSvg).toHaveBeenCalledTimes(1)
    expect(ticketQrSvg).toHaveBeenCalledWith(VALID_CODE, 240)
  })

  it('renders a QR at least 200 px wide so it scans at the door on a 360 px phone (8.2)', async () => {
    await mountLoaded([ticket()])

    expect(Number.isFinite(requestedQrSize())).toBe(true)
    expect(requestedQrSize()).toBeGreaterThanOrEqual(200)
  })

  it('omits the seat line and copes with missing event date parts', async () => {
    const wrapper = await mountLoaded([
      ticket({
        seat: null,
        event: { id: 7, name: 'Club Night', venue: 'Studio', city: 'Krakow', date: null, startsAt: null },
      }),
    ])

    expect(wrapper.find('.ticket-seat').exists()).toBe(false)
    expect(wrapper.get('.ticket-when').text()).toBe('-')
  })

  it('stamps a USED ticket with its status in text and renders no QR or canvas (8.3)', async () => {
    const wrapper = await mountLoaded([ticket({ code: USED_CODE, status: 'USED' })])

    const card = wrapper.get('.ticket-card')
    expect(card.attributes('data-status')).toBe('used')
    expect(card.get('[data-testid="ticket-cancel-stamp"]').text()).toBe('Used')
    expect(card.get('.ticket-status').text()).toBe('Used')

    expect(wrapper.find('[data-testid="ticket-qr"]').exists()).toBe(false)
    expect(wrapper.find('canvas').exists()).toBe(false)
    expect(ticketQrSvg).not.toHaveBeenCalled()
  })

  it('stamps a VOID ticket with its status in text and renders no QR or canvas (8.3)', async () => {
    const wrapper = await mountLoaded([ticket({ code: VOID_CODE, status: 'VOID' })])

    const card = wrapper.get('.ticket-card')
    expect(card.attributes('data-status')).toBe('void')
    expect(card.get('[data-testid="ticket-cancel-stamp"]').text()).toBe('Void')
    expect(card.get('.ticket-status').text()).toBe('Void')

    expect(wrapper.find('[data-testid="ticket-qr"]').exists()).toBe(false)
    expect(wrapper.find('canvas').exists()).toBe(false)
    expect(ticketQrSvg).not.toHaveBeenCalled()
  })

  it('shows a friendly not-found state when the tickets answer 404', async () => {
    await signInAtTickets()
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: {
        status: 404,
        body: { title: 'Booking Not Found', detail: 'No reservation 42', status: 404 },
      },
    })

    const wrapper = mountTickets()
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe(NOT_FOUND_MESSAGE)
    expect(wrapper.find('.retry-button').exists()).toBe(false)
    expect(wrapper.find('.ticket-card').exists()).toBe(false)
    expect(ticketQrSvg).not.toHaveBeenCalled()
  })

  it('shows the server detail when the reservation is not confirmed', async () => {
    await signInAtTickets()
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: {
        status: 409,
        body: { title: 'Booking Not Confirmed', detail: 'Tickets exist only for paid reservations', status: 409 },
      },
    })

    const wrapper = mountTickets()
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe('Tickets exist only for paid reservations')
    expect(wrapper.find('.retry-button').exists()).toBe(false)
  })

  it('shows the availability message with a retry that fetches the tickets again', async () => {
    await signInAtTickets()
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: [
        { status: 503, body: {} },
        { status: 200, body: [ticket()] },
      ],
    })

    const wrapper = mountTickets()
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe(UNAVAILABLE_MESSAGE)
    expect(wrapper.get('.retry-button').text()).toBe('Try again')

    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(wrapper.find('.load-error').exists()).toBe(false)
    expect(wrapper.findAll('.ticket-card')).toHaveLength(1)
    expect(requestedCalls().filter((call) => call === `GET ${TICKETS_PATH}`)).toHaveLength(2)
  })

  it('still offers Try again when the retry runs into the same failure', async () => {
    await signInAtTickets()
    mockEndpoints({ [`GET ${TICKETS_PATH}`]: { status: 503, body: {} } })

    const wrapper = mountTickets()
    await flushPromises()

    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe(UNAVAILABLE_MESSAGE)
    expect(wrapper.get('.retry-button').text()).toBe('Try again')
    expect(requestedCalls().filter((call) => call === `GET ${TICKETS_PATH}`)).toHaveLength(2)
  })

  it('renders all tickets of a multi-ticket reservation', async () => {
    const wrapper = await mountLoaded([
      ticket(),
      ticket({ code: USED_CODE, status: 'USED' }),
      ticket({ code: VOID_CODE, status: 'VOID' }),
    ])

    expect(wrapper.findAll('.ticket-card')).toHaveLength(3)
    expect(wrapper.findAll('[data-testid="ticket-qr"]')).toHaveLength(1)
    expect(wrapper.findAll('[data-testid="ticket-cancel-stamp"]')).toHaveLength(2)
  })
})
