import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import MyTicketsView from './MyTicketsView.vue'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { BookingTicket } from '../api/tickets'

const { ticketQrSvg } = vi.hoisted(() => ({ ticketQrSvg: vi.fn<(code: string) => string>() }))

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

/** Stubs `fetch` per `<METHOD> <path>`; anything unexpected answers 404. */
function mockEndpoints(replies: Record<string, Reply>): void {
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const key = `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`
    const reply = replies[key]
    return asResponse(reply?.status ?? 404, reply?.body)
  })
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

  it('renders every field and a QR from the ticket code only for a VALID ticket', async () => {
    const wrapper = await mountLoaded([ticket()])

    const card = wrapper.get('.ticket-card')
    expect(card.get('.ticket-event-name').text()).toBe('Jazz Evening')
    expect(card.get('.ticket-venue').text()).toBe('Blue Note Club')
    expect(card.get('.ticket-city').text()).toBe('Warsaw')
    expect(card.get('.ticket-when').text()).toBe('2026-06-15 19:30')
    expect(card.get('.ticket-seat').text()).toBe('Parter A 3')
    expect(card.get('.ticket-status-badge').text()).toBe('Valid')

    const qr = card.get('[data-testid="ticket-qr"]')
    expect(qr.find('svg').exists()).toBe(true)
    expect(qr.html()).toContain(`data-qr-source="${VALID_CODE}"`)
    expect(ticketQrSvg).toHaveBeenCalledTimes(1)
    expect(ticketQrSvg).toHaveBeenCalledWith(VALID_CODE)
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

  it('labels a USED ticket in text and renders no QR', async () => {
    const wrapper = await mountLoaded([ticket({ code: USED_CODE, status: 'USED' })])

    expect(wrapper.get('.ticket-status-badge').text()).toBe('Used')
    expect(wrapper.find('[data-testid="ticket-qr"]').exists()).toBe(false)
    expect(wrapper.find('svg').exists()).toBe(false)
    expect(ticketQrSvg).not.toHaveBeenCalled()
  })

  it('labels a VOID ticket in text and renders no QR', async () => {
    const wrapper = await mountLoaded([ticket({ code: VOID_CODE, status: 'VOID' })])

    expect(wrapper.get('.ticket-status-badge').text()).toBe('Void')
    expect(wrapper.find('[data-testid="ticket-qr"]').exists()).toBe(false)
    expect(wrapper.find('svg').exists()).toBe(false)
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

    expect(wrapper.get('.load-error').text()).toBe(NOT_FOUND_MESSAGE)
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

    expect(wrapper.get('.load-error').text()).toBe('Tickets exist only for paid reservations')
  })

  it('shows the availability message when the service is down', async () => {
    await signInAtTickets()
    mockEndpoints({ [`GET ${TICKETS_PATH}`]: { status: 503, body: {} } })

    const wrapper = mountTickets()
    await flushPromises()

    expect(wrapper.get('.load-error').text()).toBe(UNAVAILABLE_MESSAGE)
  })

  it('renders all tickets of a multi-ticket reservation', async () => {
    const wrapper = await mountLoaded([
      ticket(),
      ticket({ code: USED_CODE, status: 'USED' }),
      ticket({ code: VOID_CODE, status: 'VOID' }),
    ])

    expect(wrapper.findAll('.ticket-card')).toHaveLength(3)
    expect(wrapper.findAll('[data-testid="ticket-qr"]')).toHaveLength(1)
  })
})
