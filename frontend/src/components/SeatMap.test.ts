import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'

import SeatMap from './SeatMap.vue'
import Alert from './ui/Alert.vue'
import BookingSummary from './BookingSummary.vue'
import { router, setupUnauthorizedRedirect } from '../router'
import { resetAuth } from '../composables/useAuth'
import {
  declarationsBeyondInteractionCap,
  declarationsWithDelay,
  hasInstantChangeFallback,
  stylesOf,
} from '../styles/reducedMotion'
import type { Booking } from '../api/bookings'
import type { Event } from '../api/events'
import type { Seat, SeatMap as SeatMapDto, SeatSector } from '../api/seats'

const TOKEN_KEY = 'auth.token'
const PROFILE_KEY = 'auth.profile'

/** Raw component text: scoped styles and template wiring cannot be inspected through jsdom. */
const seatMapSources = import.meta.glob('./SeatMap.vue', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>
const EVENT_PATH = '/api/events/7'
const SEATS_PATH = '/api/events/7/seats'
const BOOKINGS_PATH = '/api/bookings'
const BOOKING_PATH = '/api/bookings/42'

/** Bookable event every test gets by default; individual tests override what they assert on. */
function publishedEvent(overrides: Partial<Event> = {}): Event {
  return {
    id: 7,
    name: 'Jazz in the Park',
    venue: 'Old Town Hall',
    city: 'Warsaw',
    description: 'An evening of jazz',
    date: '2025-06-15',
    status: 'PUBLISHED',
    availableTickets: 40,
    price: 50,
    ...overrides,
  }
}

const sectors: SeatSector[] = [
  { id: 1, name: 'Standard', price: 50 },
  { id: 2, name: 'VIP', price: 129.99 },
]

function seat(
  id: number,
  sectorId: number,
  sectorName: string,
  row: string,
  number: number,
  status: Seat['status'],
  price: number,
): Seat {
  return { id, sectorId, sectorName, row, number, status, price }
}

const standardFreeRowA = Array.from({ length: 8 }, (_, i) => seat(101 + i, 1, 'Standard', 'A', i + 1, 'FREE', 50))
const standardFreeRowB = Array.from({ length: 8 }, (_, i) => seat(111 + i, 1, 'Standard', 'B', i + 1, 'FREE', 50))

function seatMap(): SeatMapDto {
  return {
    eventId: 7,
    sectors,
    seats: [
      ...standardFreeRowA,
      ...standardFreeRowB,
      seat(121, 1, 'Standard', 'C', 1, 'HELD', 50),
      seat(122, 1, 'Standard', 'C', 2, 'SOLD', 50),
      seat(201, 2, 'VIP', 'A', 1, 'FREE', 129.99),
      seat(202, 2, 'VIP', 'A', 2, 'HELD', 129.99),
      seat(203, 2, 'VIP', 'A', 3, 'SOLD', 129.99),
    ],
  }
}

/** 12 Standard rows (A-L) x2 free + 10 VIP rows (M-V) x1 free = 22 rows, over the jump threshold. */
function largeSeatMap(): SeatMapDto {
  const seats: Seat[] = []
  const standardRows = 'ABCDEFGHIJKL'.split('')
  standardRows.forEach((row, index) => {
    seats.push(seat(1001 + index * 2, 1, 'Standard', row, 1, 'FREE', 50))
    seats.push(seat(1001 + index * 2 + 1, 1, 'Standard', row, 2, 'FREE', 50))
  })
  'MNOPQRSTUV'.split('').forEach((row, index) => {
    seats.push(seat(2001 + index, 2, 'VIP', row, 1, 'FREE', 129.99))
  })
  return { eventId: 7, sectors, seats }
}


const confirmed: Booking = {
  id: 42,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 2,
  status: 'PENDING_PAYMENT',
  amount: 100,
  expiresAt: '2025-07-20T10:15:00',
}

const seatBooking: Booking = {
  ...confirmed,
  seats: [
    { seatId: 101, sectorName: 'Standard', row: 'A', number: 1, price: 50 },
    { seatId: 201, sectorName: 'VIP', row: 'A', number: 1, price: 50 },
  ],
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
  const endpoints: Record<string, Reply> = {
    [`GET ${EVENT_PATH}`]: { status: 200, body: publishedEvent() },
    ...replies,
  }
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const key = `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`
    const reply = endpoints[key] ?? { status: 404, body: { title: 'Not Found', detail: `Unexpected call ${key}` } }
    return asResponse(reply.status, reply.body)
  })
}

function callsTo(method: string, path: string): number {
  return vi
    .mocked(globalThis.fetch)
    .mock.calls.filter(([input, init]) => String(input) === path && (init?.method ?? 'GET').toUpperCase() === method).length
}

/**
 * Stubs the endpoints like {@link mockEndpoints} but keeps the `POST /api/bookings` response pending
 * until the returned settle function hands it over, so a test can observe the in-flight state (4.6/8.3).
 */
function mockEndpointsWithPendingBooking(replies: Record<string, Reply>): (reply: Reply) => void {
  let settleBooking!: (reply: Reply) => void
  const bookingReply = new Promise<Reply>((resolve) => {
    settleBooking = resolve
  })
  const endpoints: Record<string, Reply> = {
    [`GET ${EVENT_PATH}`]: { status: 200, body: publishedEvent() },
    ...replies,
  }
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const key = `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`
    const reply =
      key === `POST ${BOOKINGS_PATH}`
        ? await bookingReply
        : (endpoints[key] ?? { status: 404, body: { title: 'Not Found', detail: `Unexpected call ${key}` } })
    return asResponse(reply.status, reply.body)
  })
  return (reply: Reply) => settleBooking(reply)
}

async function signInAtSeatMap(): Promise<void> {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-signed-in')
  resetAuth()
  setupUnauthorizedRedirect()
  await router.replace('/events/7/seats')
}

function mountSeatMap() {
  return mount(SeatMap, { global: { plugins: [router] } })
}

/**
 * Blocks the real navigation to the code-split payment screen (N5) so its lazy chunk is never fetched
 * mid-test; the returned spy still records the `router.replace` call the component makes on success.
 */
function stubRouterReplace() {
  return vi.spyOn(router, 'replace').mockResolvedValue(undefined)
}

/** The `{ name, params }` every successful seat reservation must send the customer to (6.1). */
const PAYMENT_TARGET = { name: 'booking-details', params: { id: 42 } } as const

/** Mounts into the document body so real focus moves (and document.activeElement) work in jsdom. */
function mountSeatMapAttached() {
  return mount(SeatMap, { global: { plugins: [router] }, attachTo: document.body })
}

function seatElement(wrapper: ReturnType<typeof mountSeatMap>, seatId: number): HTMLButtonElement | null {
  const node: unknown = wrapper.element.querySelector(`[data-seat-id="${seatId}"]`)
  return node instanceof HTMLButtonElement ? node : null
}

async function focusSeat(wrapper: ReturnType<typeof mountSeatMap>, seatId: number): Promise<void> {
  seatElement(wrapper, seatId)?.focus()
  await nextTick()
}

function activeSeatId(): string | null {
  return document.activeElement instanceof HTMLElement ? (document.activeElement.dataset.seatId ?? null) : null
}

const normalize = (text: string) => text.replace(/\u00A0/g, ' ')

/** True when `first` comes before `second` in document order; the stage and the key must sit on top. */
function precedes(first: Element, second: Element): boolean {
  return (
    (first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING) ===
    Node.DOCUMENT_POSITION_FOLLOWING
  )
}

/** 25 seats x 80 rows = 2,000 seats, the plan size the map has to stay smooth on (6.1). */
function hugeSeatMap(): SeatMapDto {
  const seats: Seat[] = []
  for (let i = 0; i < 2000; i += 1) {
    seats.push(seat(5000 + i, 1, 'Standard', `R${Math.floor(i / 25)}`, (i % 25) + 1, i % 9 === 0 ? 'SOLD' : 'FREE', 50))
  }
  return { eventId: 7, sectors: [{ id: 1, name: 'Standard', price: 50 }], seats }
}

/** Body of the single POST to the booking API, parsed back from the fetch spy. */
function bookingRequestBody(): Record<string, unknown> {
  const call = vi
    .mocked(globalThis.fetch)
    .mock.calls.find(
      ([input, init]) =>
        String(input) === BOOKINGS_PATH && (init?.method ?? 'GET').toUpperCase() === 'POST',
    )
  expect(call).toBeDefined()
  return JSON.parse(String(call?.[1]?.body)) as Record<string, unknown>
}

describe('SeatMap', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    setupUnauthorizedRedirect()
    await router.replace('/')
  })

  it('renders every sector with its price and all seats grouped by row', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    expect(wrapper.findAll('.sector')).toHaveLength(2)
    const text = normalize(wrapper.text())
    expect(text).toContain('Standard')
    expect(text).toContain('VIP')
    expect(text).toContain('50,00 zł')
    expect(text).toContain('129,99 zł')
    expect(text).toContain('Row A')
    expect(text).toContain('Row B')
    expect(text).toContain('Row C')
    expect(wrapper.findAll('.seat')).toHaveLength(21)
    expect(wrapper.findAll('.seat--free')).toHaveLength(17)
    expect(wrapper.findAll('.seat--held')).toHaveLength(2)
    expect(wrapper.findAll('.seat--sold')).toHaveLength(2)
  })

  it('names the seat flow "Choose seats" and links back to booking without seats (#319)', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    expect(wrapper.get('.map-heading').text()).toBe('Choose seats')
    const link = wrapper.get('.book-without-seats-link')
    expect(link.text()).toBe('Book without choosing seats')
    expect(link.attributes('href')).toBe('/book/7')
  })

  it('wraps every sector rows in its own horizontal scroll container with sticky row labels', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const sectors = wrapper.findAll('.sector')
    expect(sectors).toHaveLength(2)
    for (const sector of sectors) {
      const scroller = sector.find('.seat-grid-scroll')
      expect(scroller.exists()).toBe(true)
      const rows = sector.findAll('.seat-row')
      expect(rows.length).toBeGreaterThan(0)
      for (const row of rows) {
        expect(row.element.closest('.seat-grid-scroll')).not.toBeNull()
        expect(row.find('.row-label').exists()).toBe(true)
      }
    }
    // No seat row leaks out of a scroll container into the document body flow.
    for (const row of wrapper.findAll('.seat-row')) {
      expect(row.element.closest('.seat-grid-scroll')).not.toBeNull()
    }
  })

  it('keeps every seat and row after wrapping the grid in the scroll container', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    expect(wrapper.findAll('.seat')).toHaveLength(21)
    expect(wrapper.findAll('.seat-row')).toHaveLength(4)
    expect(wrapper.findAll('.row-label').map((label) => label.text())).toEqual([
      'Row A',
      'Row B',
      'Row C',
      'Row A',
    ])
    for (const seat of wrapper.findAll('.seat')) {
      expect(seat.element.closest('.seat-row')).not.toBeNull()
    }
  })


  it('marks held and sold seats as disabled so they cannot be selected', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const held = wrapper.findAll('.seat--held')
    const sold = wrapper.findAll('.seat--sold')
    expect(held[0]?.attributes('disabled')).toBeDefined()
    expect(sold[0]?.attributes('disabled')).toBeDefined()

    await held[0]?.trigger('click')
    await sold[0]?.trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.selected-seat')).toHaveLength(0)
    expect(normalize(wrapper.get('.total').text())).toContain('0,00 zł')
  })

  it('toggles a free seat on click and updates the summary total', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const first = wrapper.findAll('.seat--free')[0]
    await first?.trigger('click')
    await flushPromises()

    expect(first?.attributes('aria-pressed')).toBe('true')
    expect(wrapper.findAll('.selected-seat')).toHaveLength(1)
    expect(normalize(wrapper.get('.total').text())).toContain('50,00 zł')

    await first?.trigger('click')
    await flushPromises()

    expect(first?.attributes('aria-pressed')).toBe('false')
    expect(wrapper.findAll('.selected-seat')).toHaveLength(0)
    expect(normalize(wrapper.get('.total').text())).toContain('0,00 zł')
  })

  it('sums the prices of the selected seats from different sectors', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    const vip = wrapper.findAll('.seat--free').find((b) => (b.attributes('aria-label') ?? '').includes('VIP'))
    await vip?.trigger('click')
    await flushPromises()

    expect(normalize(wrapper.get('.total').text())).toContain('179,99 zł')
  })

  it('disables the reserve button with a visible reason while no seat is selected', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const reserveButton = () => wrapper.get('button.reserve')
    expect(reserveButton().attributes('disabled')).toBeDefined()
    expect(wrapper.get('.reserve-reason').text()).toBe('Select at least one seat')

    await wrapper.findAll('.seat--free')[0]?.trigger('click')
    await flushPromises()

    expect(reserveButton().attributes('disabled')).toBeUndefined()
    expect(wrapper.find('.reserve-reason').exists()).toBe(false)
  })

  it('refuses an eleventh seat and shows the limit message in the visible summary', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    for (let i = 0; i < 10; i += 1) {
      await free[i]?.trigger('click')
    }
    await flushPromises()

    expect(wrapper.findAll('.selected-seat')).toHaveLength(10)
    expect(wrapper.get('button.reserve').attributes('disabled')).toBeUndefined()

    await wrapper.findAll('.seat--free')[10]?.trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.selected-seat')).toHaveLength(10)
    expect(wrapper.get('.selection-announcement').text()).toBe('You can select up to 10 seats')
    expect(wrapper.get('.summary').text()).toContain('You can select up to 10 seats')
    expect(wrapper.get('button.reserve').attributes('disabled')).toBeUndefined()
  })

  it('updates count, total and list with a single click and lists every selected seat', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    await wrapper.findAll('.seat--free')[0]?.trigger('click')
    await flushPromises()

    expect(wrapper.get('.selection-count').text()).toContain('1')
    expect(normalize(wrapper.get('.total').text())).toContain('50,00 zł')
    const selected = wrapper.findAll('.selected-seat')
    expect(selected).toHaveLength(1)
    const text = normalize(selected[0]?.text() ?? '')
    expect(text).toContain('Standard')
    expect(text).toContain('Row A')
    expect(text).toContain('Seat 1')
    expect(text).toContain('50,00 zł')
    expect(selected[0]?.find('button.remove-seat').exists()).toBe(true)
  })

  it('removes a single seat through its remove control and clears everything with Clear all', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    await free[1]?.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.selected-seat')).toHaveLength(2)

    await wrapper.findAll('.remove-seat')[0]?.trigger('click')
    await flushPromises()

    const remaining = wrapper.findAll('.selected-seat')
    expect(remaining).toHaveLength(1)
    expect(normalize(remaining[0]?.text() ?? '')).toContain('Seat 2')

    await wrapper.get('button.clear-all').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.selected-seat')).toHaveLength(0)
    expect(wrapper.get('.selection-count').text()).toContain('0')
    expect(normalize(wrapper.get('.total').text())).toContain('0,00 zł')
  })

  it('shows the empty state in the summary and collects no customer name', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    expect(wrapper.get('.summary-empty').text()).toBe('Select seats on the map')
    expect(wrapper.find('#customer-name').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('Customer name')

    await wrapper.findAll('.seat--free')[0]?.trigger('click')
    await flushPromises()

    expect(wrapper.find('.summary-empty').exists()).toBe(false)
  })

  it('reloads the seat map when the refresh button is clicked', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    vi.mocked(globalThis.fetch).mockClear()
    await wrapper.get('button.refresh').trigger('click')
    await flushPromises()

    expect(callsTo('GET', SEATS_PATH)).toBe(1)
  })

  it('names the conflicting seats next to the reserve button on a 409, keeps the rest and allows an immediate retry', async () => {
    await signInAtSeatMap()
    mockEndpoints({
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
      [`POST ${BOOKINGS_PATH}`]: {
        status: 409,
        body: {
          title: 'Conflict',
          detail: 'Some of the selected seats are no longer available',
          status: 409,
          unavailableSeats: [
            { id: 101, sectorName: 'Standard', row: 'A', number: 1, status: 'SOLD' },
            { id: 102, sectorName: 'Standard', row: 'A', number: 2, status: 'HELD' },
          ],
        },
      },
    })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    await free[1]?.trigger('click')
    await free[2]?.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.selected-seat')).toHaveLength(3)
    expect(normalize(wrapper.get('.total').text())).toContain('150,00 zł')

    vi.mocked(globalThis.fetch).mockClear()
    await wrapper.get('button.reserve').trigger('click')
    await flushPromises()

    const summary = wrapper.get('aside.summary')
    expect(summary.find('button.reserve').exists()).toBe(true)
    expect(summary.get('.reserve-error').text()).toBe('Some of the selected seats are no longer available')
    const unavailable = summary.findAll('.unavailable-seat').map((li) => normalize(li.text()))
    expect(unavailable).toHaveLength(2)
    expect(unavailable.join(' ')).toContain('Standard, Row A, Seat 1')
    expect(unavailable.join(' ')).toContain('Standard, Row A, Seat 2')
    expect(summary.find('.lost-seat').exists()).toBe(false)

    const kept = wrapper.findAll('.selected-seat')
    expect(kept).toHaveLength(1)
    expect(kept[0]?.text()).toContain('Seat 3')
    expect(normalize(wrapper.get('.total').text())).toContain('50,00 zł')
    const spoken = normalize(wrapper.get('.selection-announcement').text())
    expect(spoken).toContain('Standard, Row A, Seat 1')
    expect(spoken).toContain('Standard, Row A, Seat 2')
    expect(spoken).toContain('New total')

    expect(wrapper.get('button.reserve').attributes('disabled')).toBeUndefined()
    expect(callsTo('POST', BOOKINGS_PATH)).toBe(1)
    expect(callsTo('GET', SEATS_PATH)).toBe(1)

    mockEndpoints({
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
      [`POST ${BOOKINGS_PATH}`]: { status: 201, body: seatBooking },
    })
    const replace = stubRouterReplace()
    vi.mocked(globalThis.fetch).mockClear()
    await wrapper.get('button.reserve').trigger('click')
    await flushPromises()
    await flushPromises()

    expect(callsTo('POST', BOOKINGS_PATH)).toBe(1)
    expect(replace).toHaveBeenCalledWith(PAYMENT_TARGET)
    expect(callsTo('GET', BOOKING_PATH)).toBe(0)
    expect(wrapper.find('.confirmation').exists()).toBe(false)
  })

  it('negative: restores the plain label, the enabled button and seat editing when the pending booking fails', async () => {
    await signInAtSeatMap()
    const settleBooking = mockEndpointsWithPendingBooking({
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
    })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    await flushPromises()

    const replace = stubRouterReplace()
    await wrapper.get('button.reserve').trigger('click')
    await nextTick()
    expect(wrapper.get('button.reserve').text()).toBe('Reserving...')

    await wrapper.get('.selected-seat button.remove-seat').trigger('click')
    expect(wrapper.findAll('.selected-seat')).toHaveLength(1)

    settleBooking({ status: 503, body: undefined })
    await flushPromises()

    const reserveButton = () => wrapper.get('button.reserve')
    expect(reserveButton().text()).toBe('Reserve seats')
    expect(reserveButton().attributes('disabled')).toBeUndefined()
    expect(reserveButton().attributes('aria-busy')).toBeUndefined()
    expect(wrapper.get('.reserve-error').text()).toBe('Booking is temporarily unavailable, please try again later')
    expect(replace).not.toHaveBeenCalled()
    expect(wrapper.findAll('.selected-seat')).toHaveLength(1)

    await free[1]?.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.selected-seat')).toHaveLength(2)
    expect(normalize(wrapper.get('.total').text())).toContain('100,00 zł')
  })

  it('names a selected seat that became SOLD when a reload prunes the selection', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    await free[1]?.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.selected-seat')).toHaveLength(2)

    const takenSeats: SeatMapDto = {
      ...seatMap(),
      seats: seatMap().seats.map((s) => (s.id === 102 ? { ...s, status: 'SOLD' as const } : s)),
    }
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: takenSeats } })
    await wrapper.get('button.refresh').trigger('click')
    await flushPromises()

    const kept = wrapper.findAll('.selected-seat')
    expect(kept).toHaveLength(1)
    expect(kept[0]?.text()).toContain('Seat 1')
    expect(normalize(wrapper.get('.total').text())).toContain('50,00 zł')

    const summary = wrapper.get('aside.summary')
    const lost = summary.findAll('.lost-seat')
    expect(lost).toHaveLength(1)
    expect(lost[0]?.text()).toContain('Standard, Row A, Seat 2')
    expect(lost[0]?.text()).toContain('(SOLD)')
    expect(summary.find('.reserve-error').exists()).toBe(false)
    expect(summary.find('.unavailable-seat').exists()).toBe(false)

    const spoken = normalize(wrapper.get('.selection-announcement').text())
    expect(spoken).toContain('Standard, Row A, Seat 2')
    expect(spoken).toContain('New total')
  })

  it('keeps the rendered seats while a refresh is pending and focus and selection after it succeeds', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMapAttached()
    await flushPromises()

    await focusSeat(wrapper, 101)
    await wrapper.get('[data-seat-id="101"]').trigger('click')
    await flushPromises()
    expect(activeSeatId()).toBe('101')
    expect(wrapper.findAll('.selected-seat')).toHaveLength(1)

    let settleRefresh!: (response: Response) => void
    const pending = new Promise<Response>((resolve) => {
      settleRefresh = resolve
    })
    vi.mocked(globalThis.fetch).mockImplementation(async (input, init) => {
      const key = `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`
      if (key === `GET ${SEATS_PATH}`) {
        return pending
      }
      return asResponse(200, publishedEvent())
    })

    await wrapper.get('button.refresh').trigger('click')
    await nextTick()

    expect(wrapper.find('.loading').exists()).toBe(false)
    expect(wrapper.find('.refreshing').exists()).toBe(true)
    expect(wrapper.findAll('.seat')).toHaveLength(21)

    settleRefresh(asResponse(200, seatMap()))
    await flushPromises()

    expect(wrapper.find('.refreshing').exists()).toBe(false)
    expect(activeSeatId()).toBe('101')
    expect(wrapper.findAll('.selected-seat')).toHaveLength(1)
    expect(wrapper.findAll('.seat')).toHaveLength(21)
    wrapper.unmount()
  })

  it('keeps the map and the conflict message when the reload after a 409 fails and offers Try again', async () => {
    await signInAtSeatMap()
    mockEndpoints({
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
      [`POST ${BOOKINGS_PATH}`]: {
        status: 409,
        body: {
          title: 'Conflict',
          detail: 'Some of the selected seats are no longer available',
          status: 409,
          unavailableSeats: [{ id: 101, sectorName: 'Standard', row: 'A', number: 1, status: 'SOLD' }],
        },
      },
    })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    await free[1]?.trigger('click')
    await flushPromises()

    mockEndpoints({
      [`GET ${SEATS_PATH}`]: {
        status: 503,
        body: { title: 'Service Unavailable', detail: 'seat-service is down', status: 503 },
      },
      [`POST ${BOOKINGS_PATH}`]: {
        status: 409,
        body: {
          title: 'Conflict',
          detail: 'Some of the selected seats are no longer available',
          status: 409,
          unavailableSeats: [{ id: 101, sectorName: 'Standard', row: 'A', number: 1, status: 'SOLD' }],
        },
      },
    })

    await wrapper.get('button.reserve').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.seat')).toHaveLength(21)
    expect(wrapper.find('.loading').exists()).toBe(false)
    const summary = wrapper.get('aside.summary')
    expect(summary.get('.reserve-error').text()).toBe('Some of the selected seats are no longer available')
    expect(summary.findAll('.unavailable-seat')).toHaveLength(1)
    expect(wrapper.get('.refresh-error').text()).toBe(
      'The seat map is temporarily unavailable, please try again later',
    )
    expect(wrapper.get('button.refresh-retry').text()).toBe('Try again')

    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })
    await wrapper.get('button.refresh-retry').trigger('click')
    await flushPromises()

    expect(wrapper.find('.refresh-error').exists()).toBe(false)
    expect(wrapper.find('.reserve-error').exists()).toBe(true)
    expect(wrapper.findAll('.seat')).toHaveLength(21)
  })

  it('keeps the whole selection and shows the message next to the button when another booking failure occurs', async () => {
    await signInAtSeatMap()
    mockEndpoints({
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
      [`POST ${BOOKINGS_PATH}`]: {
        status: 503,
        body: { title: 'Service Unavailable', detail: 'booking-service is down', status: 503 },
      },
    })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    await free[1]?.trigger('click')
    await flushPromises()

    vi.mocked(globalThis.fetch).mockClear()
    await wrapper.get('button.reserve').trigger('click')
    await flushPromises()

    const summary = wrapper.get('aside.summary')
    expect(summary.get('.reserve-error').text()).toBe('Booking is temporarily unavailable, please try again later')
    expect(summary.find('.unavailable-seat').exists()).toBe(false)
    expect(summary.find('.lost-seat').exists()).toBe(false)
    expect(wrapper.findAll('.selected-seat')).toHaveLength(2)
    expect(callsTo('GET', SEATS_PATH)).toBe(0)
  })

  it('shows the error and a retry when the seat map cannot be loaded (e.g. event not found)', async () => {
    await signInAtSeatMap()
    mockEndpoints({
      [`GET ${SEATS_PATH}`]: {
        status: 404,
        body: { title: 'Not Found', detail: 'Event not found', status: 404 },
      },
    })

    const wrapper = mountSeatMap()
    await flushPromises()

    expect(wrapper.get('.load-error').text()).toContain('Event not found')
    expect(wrapper.find('button.retry').exists()).toBe(true)

    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })
    vi.mocked(globalThis.fetch).mockClear()
    await wrapper.get('button.retry').trigger('click')
    await flushPromises()

    expect(wrapper.find('.load-error').exists()).toBe(false)
    expect(wrapper.findAll('.sector')).toHaveLength(2)
  })

  it('makes each seat a keyboard-reachable button whose label states sector, row, number, status and price', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const seat = wrapper.find('button.seat--free')
    expect(seat.exists()).toBe(true)
    const label = normalize(seat.attributes('aria-label') ?? '')
    expect(label).toContain('Standard')
    expect(label).toContain('Row A')
    expect(label).toContain('Seat 1')
    expect(label).toContain('Free')
    expect(label).toContain('50,00 zł')

    expect(seat.element.tagName).toBe('BUTTON')
    expect(seat.attributes('aria-pressed')).toBe('false')

    await seat.trigger('keydown', { key: 'Enter' })
    await flushPromises()
    expect(seat.attributes('aria-pressed')).toBe('true')
    expect(normalize(wrapper.get('.total').text())).toContain('50,00 zł')

    await seat.trigger('keydown', { key: ' ' })
    await flushPromises()
    expect(seat.attributes('aria-pressed')).toBe('false')
  })

  it('goes straight to the payment screen when the seat booking succeeds (6.1)', async () => {
    await signInAtSeatMap()
    mockEndpoints({
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
      [`POST ${BOOKINGS_PATH}`]: { status: 201, body: seatBooking },
    })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    await free[1]?.trigger('click')
    await flushPromises()

    const replace = stubRouterReplace()
    await wrapper.get('button.reserve').trigger('click')
    await flushPromises()
    await flushPromises()

    expect(replace).toHaveBeenCalledWith(PAYMENT_TARGET)
    expect(callsTo('GET', BOOKING_PATH)).toBe(0)
    expect(wrapper.text()).not.toContain('Reservation placed')
    expect(wrapper.find('.confirmation').exists()).toBe(false)
    expect(wrapper.find('.reservation-link').exists()).toBe(false)
  })

  it('shows the busy text and marks the button busy while the booking request is in flight', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    await free[1]?.trigger('click')
    await flushPromises()

    let settleBooking!: (response: Response) => void
    const pending = new Promise<Response>((resolve) => {
      settleBooking = resolve
    })
    vi.mocked(globalThis.fetch).mockImplementation(async (input, init) => {
      const method = (init?.method ?? 'GET').toUpperCase()
      const path = String(input)
      if (method === 'POST' && path === BOOKINGS_PATH) {
        return pending
      }
      return asResponse(200, seatMap())
    })

    const replace = stubRouterReplace()
    await wrapper.get('button.reserve').trigger('click')
    await nextTick()

    const reserveButton = wrapper.get('button.reserve')
    expect(reserveButton.text()).toBe('Reserving...')
    expect(reserveButton.attributes('disabled')).toBeDefined()
    expect(reserveButton.attributes('aria-busy')).toBe('true')

    settleBooking(asResponse(201, seatBooking))
    await flushPromises()
    await flushPromises()

    expect(replace).toHaveBeenCalledWith(PAYMENT_TARGET)
    expect(wrapper.find('.confirmation').exists()).toBe(false)
  })

  it('sends exactly one booking request even when the reserve button is clicked twice', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    await wrapper.findAll('.seat--free')[0]?.trigger('click')
    await flushPromises()

    let settleBooking!: (response: Response) => void
    const pending = new Promise<Response>((resolve) => {
      settleBooking = resolve
    })
    vi.mocked(globalThis.fetch).mockImplementation(async (input, init) => {
      const method = (init?.method ?? 'GET').toUpperCase()
      const path = String(input)
      if (method === 'POST' && path === BOOKINGS_PATH) {
        return pending
      }
      return asResponse(200, seatMap())
    })
    vi.mocked(globalThis.fetch).mockClear()

    const replace = stubRouterReplace()
    await wrapper.get('button.reserve').trigger('click')
    await wrapper.get('button.reserve').trigger('click')

    expect(callsTo('POST', BOOKINGS_PATH)).toBe(1)

    settleBooking(asResponse(201, seatBooking))
    await flushPromises()
    await flushPromises()

    expect(replace).toHaveBeenCalledTimes(1)
    expect(replace).toHaveBeenCalledWith(PAYMENT_TARGET)
    expect(wrapper.find('.confirmation').exists()).toBe(false)
  })

  it('ignores seat clicks and Clear all while the reservation is in flight', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.selected-seat')).toHaveLength(1)
    const totalBefore = normalize(wrapper.get('.total').text())

    let settleBooking!: (response: Response) => void
    const pending = new Promise<Response>((resolve) => {
      settleBooking = resolve
    })
    vi.mocked(globalThis.fetch).mockImplementation(async (input, init) => {
      const method = (init?.method ?? 'GET').toUpperCase()
      const path = String(input)
      if (method === 'POST' && path === BOOKINGS_PATH) {
        return pending
      }
      return asResponse(200, seatMap())
    })

    const replace = stubRouterReplace()
    await wrapper.get('button.reserve').trigger('click')
    await nextTick()
    expect(wrapper.get('button.reserve').text()).toBe('Reserving...')

    await wrapper.findAll('.seat--free')[2]?.trigger('click')
    await wrapper.get('button.clear-all').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.selected-seat')).toHaveLength(1)
    expect(normalize(wrapper.get('.total').text())).toBe(totalBefore)

    settleBooking(asResponse(201, seatBooking))
    await flushPromises()
    await flushPromises()

    expect(replace).toHaveBeenCalledWith(PAYMENT_TARGET)
    expect(wrapper.find('.confirmation').exists()).toBe(false)
  })

  it('renders a legend explaining free, selected, held and sold', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const items = wrapper.findAll('.legend-item')
    expect(items).toHaveLength(4)
    expect(items.map((item) => item.find('.legend-label').text())).toEqual(['Free', 'Selected', 'Held', 'Sold'])
    expect(items.map((item) => item.find('.legend-symbol').text())).toEqual(['\u25CB', '\u2713', '\u25D0', '\u25CF'])
  })

  it('shows a distinct selected look and restores the free look on the second click', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const first = wrapper.findAll('.seat--free')[0]
    expect(first?.classes()).toContain('seat--free')
    expect(first?.classes()).not.toContain('seat--selected')
    expect(first?.find('.seat-symbol').text()).toBe('\u25CB')
    // 6.1: the seat is a symbol only - no number, no status word inside it; the state is shape plus
    // symbol plus colour, and screen readers read it from the accessible name.
    expect(first?.text()).toBe('\u25CB')
    expect(first?.find('.seat-status').exists()).toBe(false)
    expect(first?.find('.seat-number').exists()).toBe(false)
    expect(normalize(first?.attributes('aria-label') ?? '')).toContain('Free')

    await first?.trigger('click')
    await flushPromises()

    expect(first?.classes()).toContain('seat--selected')
    expect(first?.find('.seat-symbol').text()).toBe('\u2713')
    expect(first?.text()).toBe('\u2713')
    expect(normalize(first?.attributes('aria-label') ?? '')).toContain('Selected')

    await first?.trigger('click')
    await flushPromises()

    expect(first?.classes()).not.toContain('seat--selected')
    expect(first?.find('.seat-symbol').text()).toBe('\u25CB')
    expect(normalize(first?.attributes('aria-label') ?? '')).toContain('Free')
  })

  it('exposes row, number and price on hover and focus of a free seat', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const seat = wrapper.get('button.seat--free')
    const title = normalize(seat.attributes('title') ?? '')
    expect(title).toContain('Row A')
    expect(title).toContain('Seat 1')
    expect(title).toContain('50,00 zł')

    // One delegated handler pair serves the whole plan, so the events arrive bubbling from the seat.
    await seat.trigger('mouseover')
    let details = normalize(wrapper.get('.seat-details').text())
    expect(details).toContain('Row A')
    expect(details).toContain('Seat 1')
    expect(details).toContain('50,00 zł')

    await wrapper.get('.seat-sectors').trigger('mouseleave')
    expect(wrapper.find('.seat-details').exists()).toBe(false)

    await seat.trigger('focusin')
    details = normalize(wrapper.get('.seat-details').text())
    expect(details).toContain('Row A')
    expect(details).toContain('Seat 1')
    expect(details).toContain('50,00 zł')

    await seat.trigger('focusout')
    expect(wrapper.find('.seat-details').exists()).toBe(false)
  })

  it('keeps a sold seat disabled with no hover affordance, tooltip or selection', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const sold = wrapper.get('button.seat--sold')
    expect(sold.attributes('disabled')).toBeDefined()
    expect(sold.attributes('title')).toBeUndefined()
    expect(sold.classes()).not.toContain('seat--selected')

    await sold.trigger('mouseover')
    await sold.trigger('focusin')
    expect(wrapper.find('.seat-details').exists()).toBe(false)

    await sold.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.selected-seat')).toHaveLength(0)
  })

  it('announces selection and removal politely', async () => {
    await signInAtSeatMap()
    mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

    const wrapper = mountSeatMap()
    await flushPromises()

    const region = wrapper.get('.selection-announcement')
    expect(region.attributes('role')).toBe('status')
    expect(region.text()).toBe('')

    const first = wrapper.findAll('.seat--free')[0]
    await first?.trigger('click')
    await flushPromises()

    const selected = normalize(region.text())
    expect(selected).toContain('Selected')
    expect(selected).toContain('Row A')
    expect(selected).toContain('Seat 1')
    expect(selected).toContain('50,00 zł')

    await first?.trigger('click')
    await flushPromises()

    expect(normalize(region.text())).toContain('Removed')
    expect(normalize(region.text())).toContain('Seat 1')
  })

  it('shows the event name, formatted date and venue with a link back to the event list', async () => {
    await signInAtSeatMap()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: { status: 200, body: publishedEvent({ name: 'Symphony Under Stars' }) },
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
    })

    const wrapper = mountSeatMap()
    await flushPromises()

    const header = wrapper.get('.event-header')
    expect(header.get('.event-name').text()).toBe('Symphony Under Stars')
    expect(header.get('.event-date').text()).toBe('Sun, 15 June 2025')
    expect(header.get('.event-venue').text()).toBe('Old Town Hall')
    expect(wrapper.get('.back-link').attributes('href')).toBe('/')
  })

  it('blocks a finished event with a message, disabled seats and no reserve action', async () => {
    await signInAtSeatMap()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: { status: 200, body: publishedEvent({ status: 'FINISHED', availableTickets: 0 }) },
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
    })

    const wrapper = mountSeatMap()
    await flushPromises()

    expect(wrapper.get('.event-not-bookable').text()).toBe('This event is finished')
    expect(wrapper.find('button.reserve').exists()).toBe(false)

    const first = wrapper.findAll('.seat--free')[0]
    expect(first?.attributes('disabled')).toBeDefined()
    await first?.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.selected-seat')).toHaveLength(0)
    expect(first?.attributes('aria-pressed')).toBe('false')
  })

  it('shows a sold out message and ignores seat clicks when no tickets are left', async () => {
    await signInAtSeatMap()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: { status: 200, body: publishedEvent({ availableTickets: 0 }) },
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
    })

    const wrapper = mountSeatMap()
    await flushPromises()

    expect(wrapper.get('.event-not-bookable').text()).toBe('This event is sold out')
    expect(wrapper.find('button.reserve').exists()).toBe(false)

    const free = wrapper.findAll('.seat--free')
    await free[0]?.trigger('click')
    await free[1]?.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.selected-seat')).toHaveLength(0)
    expect(wrapper.findAll('.seat--free').every((seat) => seat.attributes('disabled') !== undefined)).toBe(true)
  })

  it('shows an error with retry when the event cannot be loaded and keeps the map usable', async () => {
    await signInAtSeatMap()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: { status: 404, body: { title: 'Not Found', detail: 'Event not found', status: 404 } },
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
    })

    const wrapper = mountSeatMap()
    await flushPromises()

    expect(wrapper.get('.event-error').text()).toContain('Event not found')
    expect(wrapper.find('button.event-retry').exists()).toBe(true)
    expect(wrapper.findAll('.sector')).toHaveLength(2)

    const first = wrapper.findAll('.seat--free')[0]
    await first?.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.selected-seat')).toHaveLength(1)

    mockEndpoints({
      [`GET ${EVENT_PATH}`]: { status: 200, body: publishedEvent() },
      [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
    })
    await wrapper.get('button.event-retry').trigger('click')
    await flushPromises()

    expect(wrapper.find('.event-error').exists()).toBe(false)
    expect(wrapper.get('.event-name').text()).toBe('Jazz in the Park')
  })

  describe('keyboard grid navigation (roving tabindex)', () => {
    afterEach(() => {
      document.body.replaceChildren()
    })

    it('renders exactly one tabbable seat so Tab lands on it and continues to the summary', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      const seats = wrapper.findAll('button.seat')
      expect(seats).toHaveLength(21)
      const tabbable = seats.filter((seat) => seat.attributes('tabindex') === '0')
      expect(tabbable).toHaveLength(1)
      expect(normalize(tabbable[0]?.attributes('aria-label') ?? '')).toContain('Standard, Row A, Seat 1')
      expect(seats.filter((seat) => seat.attributes('tabindex') === '-1')).toHaveLength(20)
      // The next tabbable elements after the grid are the summary's own buttons, untouched.
      expect(wrapper.get('button.reserve').attributes('tabindex')).toBeUndefined()
    })

    it('moves focus with ArrowRight and ArrowDown while the single tabindex=0 follows', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMapAttached()
      await flushPromises()

      await focusSeat(wrapper, 103)
      expect(activeSeatId()).toBe('103')

      await wrapper.get('[data-seat-id="103"]').trigger('keydown', { key: 'ArrowRight' })
      await flushPromises()
      expect(activeSeatId()).toBe('104')
      expect(wrapper.get('[data-seat-id="104"]').attributes('tabindex')).toBe('0')
      expect(wrapper.get('[data-seat-id="103"]').attributes('tabindex')).toBe('-1')
      expect(wrapper.findAll('button.seat').filter((seat) => seat.attributes('tabindex') === '0')).toHaveLength(1)

      await wrapper.get('[data-seat-id="104"]').trigger('keydown', { key: 'ArrowDown' })
      await flushPromises()
      expect(activeSeatId()).toBe('114')

      wrapper.unmount()
    })

    it('focuses the last seat of the row with End and the first with Home', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMapAttached()
      await flushPromises()

      await focusSeat(wrapper, 103)
      await wrapper.get('[data-seat-id="103"]').trigger('keydown', { key: 'End' })
      await flushPromises()
      expect(activeSeatId()).toBe('108')

      await wrapper.get('[data-seat-id="108"]').trigger('keydown', { key: 'Home' })
      await flushPromises()
      expect(activeSeatId()).toBe('101')

      wrapper.unmount()
    })

    it('toggles the seat the Enter and Space keys were pressed on', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      const seat = wrapper.get('[data-seat-id="112"]')
      await seat.trigger('keydown', { key: 'Enter' })
      await flushPromises()
      expect(seat.attributes('aria-pressed')).toBe('true')
      expect(wrapper.findAll('.selected-seat')).toHaveLength(1)
      expect(normalize(wrapper.get('.total').text())).toContain('50,00 zł')

      await seat.trigger('keydown', { key: ' ' })
      await flushPromises()
      expect(seat.attributes('aria-pressed')).toBe('false')
      expect(wrapper.findAll('.selected-seat')).toHaveLength(0)
    })

    it('skips held and sold seats when arrowing through a row', async () => {
      await signInAtSeatMap()
      const rowWithGaps: SeatMapDto = {
        eventId: 7,
        sectors,
        seats: [
          seat(401, 1, 'Standard', 'A', 1, 'FREE', 50),
          seat(402, 1, 'Standard', 'A', 2, 'HELD', 50),
          seat(403, 1, 'Standard', 'A', 3, 'SOLD', 50),
          seat(404, 1, 'Standard', 'A', 4, 'FREE', 50),
        ],
      }
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: rowWithGaps } })

      const wrapper = mountSeatMapAttached()
      await flushPromises()

      await focusSeat(wrapper, 401)
      await wrapper.get('[data-seat-id="401"]').trigger('keydown', { key: 'ArrowRight' })
      await flushPromises()
      expect(activeSeatId()).toBe('404')

      await wrapper.get('[data-seat-id="404"]').trigger('keydown', { key: 'ArrowLeft' })
      await flushPromises()
      expect(activeSeatId()).toBe('401')

      wrapper.unmount()
    })

    it('keeps focus at the grid edges instead of moving off the map', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMapAttached()
      await flushPromises()

      // Last free seat of the last all-free Standard row: row right, and down into the HELD/SOLD row.
      await focusSeat(wrapper, 118)
      await wrapper.get('[data-seat-id="118"]').trigger('keydown', { key: 'ArrowRight' })
      await flushPromises()
      expect(activeSeatId()).toBe('118')

      await wrapper.get('[data-seat-id="118"]').trigger('keydown', { key: 'ArrowDown' })
      await flushPromises()
      expect(activeSeatId()).toBe('118')

      // VIP has a single row: up and down both leave the focus alone.
      await focusSeat(wrapper, 201)
      await wrapper.get('[data-seat-id="201"]').trigger('keydown', { key: 'ArrowUp' })
      await flushPromises()
      expect(activeSeatId()).toBe('201')

      await wrapper.get('[data-seat-id="201"]').trigger('keydown', { key: 'ArrowDown' })
      await flushPromises()
      expect(activeSeatId()).toBe('201')
      expect(wrapper.findAll('button.seat').filter((seat) => seat.attributes('tabindex') === '0')).toHaveLength(1)

      wrapper.unmount()
    })
  })

  describe('sector/row jump control (large plans)', () => {
    afterEach(() => {
      document.body.replaceChildren()
    })

    it('shows the control with the sectors and the rows of the selected sector above 20 rows', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: largeSeatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      expect(wrapper.find('.jump-control').exists()).toBe(true)
      expect(wrapper.findAll('.jump-control option').map((option) => option.text())).toEqual([
        'Standard',
        'VIP',
        ...'ABCDEFGHIJKL'.split(''),
      ])

      await wrapper.get('.jump-sector').setValue(2)
      await flushPromises()
      expect(wrapper.get('.jump-row').findAll('option').map((option) => option.text())).toEqual([
        ...'MNOPQRSTUV'.split(''),
      ])
    })

    it('moves the roving focus to the chosen row first seat and scrolls its grid on Go', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: largeSeatMap() } })

      const scrollIntoView = vi.fn()
      Element.prototype.scrollIntoView = scrollIntoView

      const wrapper = mountSeatMapAttached()
      await flushPromises()

      const firstSeatOfRowL = document.querySelector<HTMLElement>(
        '.sector[data-sector-id="1"] .seat-row[data-row="L"] button',
      )
      expect(firstSeatOfRowL).not.toBeNull()

      await wrapper.get('.jump-row').setValue('L')
      await flushPromises()
      await wrapper.get('.jump-go').trigger('click')
      await flushPromises()

      expect(scrollIntoView).toHaveBeenCalled()
      expect(document.activeElement).toBe(firstSeatOfRowL)
      expect(firstSeatOfRowL?.getAttribute('tabindex')).toBe('0')
      expect(wrapper.findAll('button.seat').filter((seat) => seat.attributes('tabindex') === '0')).toHaveLength(1)

      wrapper.unmount()
      delete (Element.prototype as unknown as Record<string, unknown>).scrollIntoView
    })

    it('hides the jump control for plans of 20 rows or fewer', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      expect(wrapper.find('.jump-control').exists()).toBe(false)
      expect(wrapper.findAll('select')).toHaveLength(0)
    })
  })

  describe('compact map, shared summary and the account name (issue #296)', () => {
    it('puts the stage above every sector and the key above the plan', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      expect(normalize(wrapper.get('.stage').text())).toBe('Stage')
      expect(precedes(wrapper.get('.stage').element, wrapper.get('.sector').element)).toBe(true)
      expect(precedes(wrapper.get('.legend').element, wrapper.get('.seat-sectors').element)).toBe(true)
    })

    it('renders every seat as a symbol only, with one distinct glyph per state', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      const glyphs = new Set(['\u25CB', '\u25D0', '\u25CF', '\u2713'])
      const seats = wrapper.findAll('.seat')
      expect(seats.length).toBeGreaterThan(0)
      for (const seat of seats) {
        // 6.1: no number and no status word inside a seat - the symbol span is all it holds.
        expect(glyphs.has(seat.text())).toBe(true)
        const [only] = seat.findAll('*')
        expect(only).toBeDefined()
        expect(only?.attributes('aria-hidden')).toBe('true')
      }
      expect(wrapper.get('button.seat--free .seat-symbol').text()).toBe('\u25CB')
      expect(wrapper.get('button.seat--held .seat-symbol').text()).toBe('\u25D0')
      expect(wrapper.get('button.seat--sold .seat-symbol').text()).toBe('\u25CF')
      expect(normalize(wrapper.get('button.seat--free').attributes('aria-label') ?? '')).toContain(
        'Standard, Row A, Seat 1, Free, 50,00 z\u0142',
      )
    })

    it('shows the running selection through the shared BookingSummary, with a price per seat', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      const standard = wrapper.findAll('.seat--free')[0]
      const vip = wrapper.findAll('.seat--free').find((seat) => (seat.attributes('aria-label') ?? '').includes('VIP'))
      await standard?.trigger('click')
      await vip?.trigger('click')
      await flushPromises()

      const summary = wrapper.get('aside.summary')
      expect(summary.findComponent(BookingSummary).exists()).toBe(true)
      const lines = summary.findAll('.selected-seat').map((line) => normalize(line.text()))
      expect(lines).toHaveLength(2)
      expect(lines.join(' ')).toContain('50,00 z\u0142')
      expect(lines.join(' ')).toContain('129,99 z\u0142')
      expect(normalize(summary.get('.total').text())).toContain('179,99 z\u0142')
    })

    it('toggles the seat whose symbol was clicked, through the one delegated click handler', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      await wrapper.get('.seat-sectors button.seat--free .seat-symbol').trigger('click')
      await flushPromises()

      expect(wrapper.findAll('.selected-seat')).toHaveLength(1)
      expect(normalize(wrapper.get('.total').text())).toContain('50,00 z\u0142')
    })

    it('keeps a 2,000 seat plan mounted with a single tab stop and a working selection', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: hugeSeatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      expect(wrapper.findAll('.seat')).toHaveLength(2000)
      const tabbable = wrapper.findAll('.seat[tabindex="0"]')
      expect(tabbable).toHaveLength(1)
      expect(tabbable[0]?.classes()).toContain('seat--free')

      const all = wrapper.findAll('.seat')
      await all[all.length - 1]?.trigger('click')
      await flushPromises()

      expect(wrapper.findAll('.selected-seat')).toHaveLength(1)
      expect(normalize(wrapper.get('.total').text())).toContain('50,00 z\u0142')
    })

    /**
     * N5: on a 2,000 seat plan, selecting or deselecting must touch the chosen seat only. A
     * MutationObserver over the grid records every attribute, text and node change the update
     * produces; none may escape the clicked seat's own subtree - a full-map re-render (Vue
     * re-writing every seat's class/text/aria even with the same value, or re-creating nodes)
     * would show up here as hundreds of records.
     */
    it('touches only the chosen seat of a 2,000 seat plan when selecting and deselecting (N5)', async () => {
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: hugeSeatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      const grid = wrapper.get('.seat-sectors').element
      const seats = Array.from(grid.querySelectorAll<HTMLButtonElement>('.seat'))
      expect(seats).toHaveLength(2000)
      const free = seats.filter((seat) => !seat.disabled)
      const first = free[0] as HTMLButtonElement
      const other = free[1] as HTMLButtonElement
      const soldSeat = seats.find((seat) => seat.disabled) as HTMLButtonElement

      const captured: MutationRecord[] = []
      const observer = new MutationObserver((records) => captured.push(...records))
      observer.observe(grid, { attributes: true, childList: true, characterData: true, subtree: true })

      /** Lets the queued MutationObserver callbacks run before the records are inspected. */
      const drain = () => new Promise<void>((resolve) => setTimeout(resolve, 0))
      /** The seat a record concerns: the target itself, or the seat owning its text node. */
      const seatOf = (record: MutationRecord): Element | null => {
        const element = record.target instanceof Element ? record.target : record.target.parentElement
        return element?.closest('[data-seat-id]') ?? null
      }
      /** Records adding or removing whole seat nodes: a seat re-created anywhere in the plan. */
      const seatNodeWrites = (records: MutationRecord[]) =>
        records.filter((record) =>
          [...record.addedNodes, ...record.removedNodes].some(
            (node) => node instanceof Element && node.closest('[data-seat-id]') !== null,
          ),
        )
      /** Everything about a seat the selection is allowed to express: node, class, aria, symbol. */
      const stateOf = (seat: HTMLButtonElement) => ({
        node: seat,
        outerHTML: seat.outerHTML,
        ariaPressed: seat.getAttribute('aria-pressed'),
        symbol: seat.querySelector('.seat-symbol')?.textContent ?? '',
      })
      const assertUntouched = (before: Array<ReturnType<typeof stateOf>>, changed: HTMLButtonElement) => {
        for (const entry of before) {
          if (entry.node === changed) {
            continue
          }
          expect(grid.contains(entry.node)).toBe(true)
          expect(entry.node.outerHTML).toBe(entry.outerHTML)
          expect(entry.node.getAttribute('aria-pressed')).toBe(entry.ariaPressed)
        }
      }

      // Select the first free seat: it turns selected, nothing else in the plan moves.
      const beforeFirst = seats.map(stateOf)
      first.click()
      await flushPromises()
      await drain()
      expect(first.getAttribute('aria-pressed')).toBe('true')
      expect(first.classList.contains('seat--selected')).toBe(true)
      expect(captured.length).toBeGreaterThan(0)
      expect(seatNodeWrites(captured)).toEqual([])
      expect(new Set(captured.map(seatOf))).toEqual(new Set([first]))
      assertUntouched(beforeFirst, first)

      // Select a second seat: the first one stays exactly as it was, unselected seats keep
      // their previous state - the sold seat included - and no seat outside the clicked one moves.
      captured.length = 0
      const beforeOther = seats.map(stateOf)
      const firstState = beforeOther[seats.indexOf(first)] as ReturnType<typeof stateOf>
      const soldState = beforeOther[seats.indexOf(soldSeat)] as ReturnType<typeof stateOf>
      other.click()
      await flushPromises()
      await drain()
      expect(other.getAttribute('aria-pressed')).toBe('true')
      expect(other.classList.contains('seat--selected')).toBe(true)
      expect(other.querySelector('.seat-symbol')?.textContent).toBe('\u2713')
      expect(seatNodeWrites(captured)).toEqual([])
      expect(new Set(captured.map(seatOf))).toEqual(new Set([other]))
      assertUntouched(beforeOther, other)
      const firstNow = stateOf(first)
      expect(firstNow.outerHTML).toBe(firstState.outerHTML)
      expect(firstNow.ariaPressed).toBe('true')

      // Deselect it again: only that seat's own subtree is written, everything else (including
      // the still-selected first seat and the never-selected sold seat) keeps its previous state.
      captured.length = 0
      const beforeRelease = seats.map(stateOf)
      other.click()
      await flushPromises()
      await drain()
      expect(other.getAttribute('aria-pressed')).toBe('false')
      expect(other.classList.contains('seat--selected')).toBe(false)
      expect(other.querySelector('.seat-symbol')?.textContent).toBe('\u25CB')
      expect(seatNodeWrites(captured)).toEqual([])
      expect(new Set(captured.map(seatOf))).toEqual(new Set([other]))
      assertUntouched(beforeRelease, other)
      expect(stateOf(first).outerHTML).toBe(firstState.outerHTML)
      expect(stateOf(soldSeat)).toEqual({
        node: soldState.node,
        outerHTML: soldState.outerHTML,
        ariaPressed: 'false',
        symbol: '\u25CF',
      })

      observer.disconnect()
    })

    it('frames the seats lost to a 409 in a danger alert beside the refreshed map', async () => {
      await signInAtSeatMap()
      mockEndpoints({
        [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
        [`POST ${BOOKINGS_PATH}`]: {
          status: 409,
          body: {
            title: 'Conflict',
            detail: 'Some of the selected seats are no longer available',
            status: 409,
            unavailableSeats: [{ id: 101, sectorName: 'Standard', row: 'A', number: 1, status: 'SOLD' }],
          },
        },
      })

      const wrapper = mountSeatMap()
      await flushPromises()

      const free = wrapper.findAll('.seat--free')
      await free[0]?.trigger('click')
      await free[1]?.trigger('click')
      await flushPromises()
      await wrapper.get('button.reserve').trigger('click')
      await flushPromises()

      const summary = wrapper.get('aside.summary')
      expect(summary.findComponent(Alert).exists()).toBe(true)
      const alert = summary.get('.alert--danger')
      expect(alert.attributes('role')).toBe('alert')
      expect(alert.element.contains(summary.get('.reserve-error').element)).toBe(true)
      expect(alert.element.contains(summary.get('.unavailable-seat').element)).toBe(true)
      expect(normalize(summary.get('.reserve-error').text())).toBe(
        'Some of the selected seats are no longer available',
      )
      expect(summary.findAll('.unavailable-seat')).toHaveLength(1)
    })

    it('reserves under the signed-in account name and never puts a customer name on the wire', async () => {
      await signInAtSeatMap()
      sessionStorage.setItem(PROFILE_KEY, JSON.stringify({ email: 'ada@example.com', displayName: 'Ada Lovelace' }))
      resetAuth()
      mockEndpoints({
        [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() },
        [`POST ${BOOKINGS_PATH}`]: { status: 201, body: seatBooking },
      })

      const wrapper = mountSeatMap()
      await flushPromises()

      expect(wrapper.find('#customer-name').exists()).toBe(false)
      await wrapper.findAll('.seat--free')[0]?.trigger('click')
      await flushPromises()
      const replace = stubRouterReplace()
      await wrapper.get('button.reserve').trigger('click')
      await flushPromises()
      await flushPromises()

      const body = bookingRequestBody()
      expect(body).toEqual({ eventId: 7, seats: [101] })
      expect(body).not.toHaveProperty('customerName')
      expect(replace).toHaveBeenCalledWith(PAYMENT_TARGET)
      expect(wrapper.find('.confirmation').exists()).toBe(false)
    })

    it('gives every seat a 24px target, a shape of its own and no listener of its own', async () => {
      const source = seatMapSources['./SeatMap.vue'] ?? ''
      expect(source).not.toBe('')

      // One delegated handler for the whole plan, no per-seat listener and no per-seat watcher.
      const seatButton = source.match(/<button\s*\n\s*v-for="seat in row\.seats"[\s\S]*?<\/button>/u)?.[0] ?? ''
      expect(seatButton).not.toBe('')
      expect(seatButton).not.toMatch(/@(?:click|mouseenter|mouseleave|focus|blur)\s*=/u)
      expect(seatButton).toMatch(/v-memo="\[/u)
      const plan = source.match(/<div\s+class="seat-sectors"[\s\S]*?>/u)?.[0] ?? ''
      expect(plan).toContain('@click="onGridClick"')
      expect(plan).toContain('@keydown="onGridKeydown"')
      expect(plan).toContain('@mouseover="onGridHover"')
      expect(plan).toContain('@focusin="onGridFocusIn"')

      // 24x24 px touch target (3.2, N4), sized from one custom property.
      expect(source).toMatch(/--seat-size:\s*24px/u)
      const seatStyle = source.match(/\.seat \{[\s\S]*?\n\}/u)?.[0] ?? ''
      expect(seatStyle).toMatch(/min-width:\s*var\(--seat-size\)/u)
      expect(seatStyle).toMatch(/min-height:\s*var\(--seat-size\)/u)

      // State never rests on colour alone: sold and selected change shape, held changes the edge.
      expect(source).toMatch(/\.seat--sold[\s\S]{0,240}border-radius:\s*var\(--radius-full\)/u)
      expect(source).toMatch(/\.seat--selected[\s\S]{0,160}border-radius:\s*var\(--radius-full\)/u)
      expect(source).toMatch(/\.seat--held[\s\S]{0,240}border-style:\s*dashed/u)
    })

    it('contains the rendering of every sector group so a 2,000 seat plan stays fluid (N5)', () => {
      const source = seatMapSources['./SeatMap.vue'] ?? ''
      expect(source).not.toBe('')

      // Off-screen sectors skip rendering work; the `auto` keyword feeds back the sector's last
      // real height, the plain 40rem is the fallback for engines without it (scrollbar steady).
      const sectorStyle = source.match(/\.sector \{[\s\S]*?\n\}/u)?.[0] ?? ''
      expect(sectorStyle).not.toBe('')
      expect(sectorStyle).toMatch(/content-visibility:\s*auto/u)
      expect(sectorStyle).toMatch(/contain-intrinsic-size:\s*auto\s+40rem/u)
      expect(sectorStyle).toMatch(/contain-intrinsic-size:\s*40rem/u)
      // Containment must not rest on `size`/`strict`: the sticky row labels live inside the sector.
      expect(sectorStyle).not.toMatch(/contain:\s*(?:strict|size)/u)

      // The containment sits beside the untouched 24 px target and symbol/shape encoding (6.4/6.2).
      expect(source).toMatch(/--seat-size:\s*24px/u)
    })

    it('pops a seat once when it is chosen, in a token beat that reduced motion switches off (#313)', async () => {
      const source = seatMapSources['./SeatMap.vue'] ?? ''
      const styles = stylesOf(source)

      // One pop, timed by a token, capped, undelayed, and answered by an immediate change (12.3).
      const selected = styles.match(/\.seat--selected \{[\s\S]*?\n\}/u)?.[0] ?? ''
      expect(selected).toContain('animation: seat-selected var(--motion-fast)')
      expect(declarationsBeyondInteractionCap(styles, 'animation')).toEqual([])
      expect(declarationsWithDelay(styles)).toEqual([])
      expect(hasInstantChangeFallback(styles)).toBe(true)
      // The legend swatch borrows the selected look but never pops with the seats.
      expect(styles).not.toMatch(/\.legend-symbol--selected[^{]*\{[^}]*animation:/u)

      // The pop rides the class that marks the chosen seat, and only that one.
      await signInAtSeatMap()
      mockEndpoints({ [`GET ${SEATS_PATH}`]: { status: 200, body: seatMap() } })

      const wrapper = mountSeatMap()
      await flushPromises()

      const seat = wrapper.findAll('.seat--free')[0]
      expect(seat?.classes()).not.toContain('seat--selected')
      await seat?.trigger('click')
      await nextTick()
      expect(seat?.classes()).toContain('seat--selected')
      expect(wrapper.findAll('.seat--selected')).toHaveLength(1)
    })
  })
})
