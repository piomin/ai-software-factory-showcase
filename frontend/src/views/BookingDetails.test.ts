import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import BookingDetails from './BookingDetails.vue'
import viewSource from './BookingDetails.vue?raw'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import { formatPln } from '../utils/formatPrice'
import {
  declarationsWithDelay,
  declarationsWithLiteralDuration,
  hasInstantChangeFallback,
  reducedMotionBlocks,
  stylesOf,
  timedDeclarations,
} from '../styles/reducedMotion'
import type { Booking, PaymentResult } from '../api/bookings'
import type { Event } from '../api/events'

const TOKEN_KEY = 'auth.token'
const BOOKING_PATH = '/api/bookings/42'
const EVENT_PATH = '/api/events/7'
const PAY_PATH = '/api/bookings/42/payments'
const CANCEL_PATH = '/api/bookings/42/cancel'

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

const paidBooking: Booking = { ...booking, status: 'CONFIRMED' }
const cancelledBooking: Booking = { ...booking, status: 'CANCELLED' }
const expiredBooking: Booking = { ...booking, status: 'EXPIRED' }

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

const accepted: PaymentResult = {
  paymentId: 9,
  status: 'SUCCESS',
  amount: 389.97,
  cardLast4: '1111',
  reason: null,
}

const declined: PaymentResult = {
  paymentId: 10,
  status: 'DECLINED',
  amount: 389.97,
  cardLast4: '0002',
  reason: 'The card was declined by the issuing bank',
}

const GOOD_CARD = { cardNumber: '4242424242421111', holderName: 'Ada Lovelace', expiry: '12/30', cvv: '123' }
const DECLINE_CARD = { cardNumber: '4242424242420002', holderName: 'Ada Lovelace', expiry: '12/30', cvv: '123' }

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

/** Stubs `fetch` per `<METHOD> <path>`; a queue answers call by call and anything unexpected 404s. */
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

function fetchCalls(): unknown[][] {
  return vi.mocked(globalThis.fetch).mock.calls
}

function postedBodies(path: string): string[] {
  return fetchCalls()
    .filter((call) => `${(call[1] as RequestInit).method} ${String(call[0])}` === `POST ${path}`)
    .map((call) => String((call[1] as RequestInit).body))
}

const mounted: VueWrapper[] = []

async function signInAtDetails(): Promise<void> {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-signed-in')
  resetAuth()
  await router.replace('/my-reservations/42')
}

const hosts: HTMLDivElement[] = []

function mountDetails(): VueWrapper {
  // The cancel dialog is a teleported modal whose keyboard handling lives on `document`.
  const host = document.createElement('div')
  document.body.appendChild(host)
  hosts.push(host)
  const wrapper = mount(BookingDetails, {
    attachTo: host,
    global: { plugins: [router], stubs: { teleport: true } },
  })
  mounted.push(wrapper)
  return wrapper
}

/** Fills the card form and presses pay; returns after the answer was processed. */
async function payWith(wrapper: VueWrapper, card: typeof GOOD_CARD): Promise<void> {
  await wrapper.get('input[name="cardNumber"]').setValue(card.cardNumber)
  await wrapper.get('input[name="holderName"]').setValue(card.holderName)
  await wrapper.get('input[name="expiry"]').setValue(card.expiry)
  await wrapper.get('input[name="cvv"]').setValue(card.cvv)
  await wrapper.get('form.payment-form').trigger('submit')
  await flushPromises()
}

async function submitEmptyForm(wrapper: VueWrapper): Promise<void> {
  await wrapper.get('form.payment-form').trigger('submit')
  await flushPromises()
}

/** Freezes the clock at an instant of the given UTC time, in a zone offset from UTC. */
function freezeAt(instant: string, zone: string): void {
  vi.stubEnv('TZ', zone)
  vi.useFakeTimers()
  vi.setSystemTime(new Date(`${instant}Z`))
}

const normalize = (text: string) => text.replace(/\u00A0/g, ' ')

/** Collapses the line breaks of a multi-node element so a sentence can be compared as a whole. */
const collapse = (text: string) => text.replace(/\s+/gu, ' ').trim()

/** jsdom implements no scrolling at all, so the success scroll is watched through a stub. */
const scrolledIntoView = vi.fn()

describe('BookingDetails', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    vi.useRealTimers()
    vi.unstubAllEnvs()
    sessionStorage.clear()
    resetAuth()
    scrolledIntoView.mockReset()
    Element.prototype.scrollIntoView = scrolledIntoView
    await router.replace('/')
  })

  afterEach(() => {
    for (const wrapper of mounted.splice(0)) {
      wrapper.unmount()
    }
    for (const host of hosts.splice(0)) {
      host.remove()
    }
    delete (Element.prototype as unknown as Record<string, unknown>).scrollIntoView
    vi.useRealTimers()
    vi.unstubAllEnvs()
  })

  it('renders the single reservation returned by the API', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.booking-id').text()).toBe('42')
    expect(wrapper.get('.event-name').text()).toBe('Jazz Evening')
    expect(wrapper.get('.booking-tickets').text()).toBe('3')
    expect(wrapper.get('.booking-status').text()).toBe('Awaiting payment')
    expect(normalize(wrapper.get('.booking-amount').text())).toBe('389,97 zł')
    expect(collapse(wrapper.get('.payment-headline').text())).toBe(
      'Reserved for you. Pay within 05:00 to keep your seats.',
    )
    expect(wrapper.get('.booking-expires').text()).toBe('Sun, 20 July 2025 · 10:15')
  })

  it('draws the reservation on a paper ticket with a poster thumbnail (req 7.2)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.find('[data-testid="ticket-stub"]').exists()).toBe(true)
    const poster = wrapper.get('[data-testid="event-poster"]')
    expect(poster.attributes('data-size')).toBe('thumbnail')
    expect(wrapper.find('.reservation-details').exists()).toBe(true)
  })

  it('emphasises the countdown during its last two minutes (req 7.2)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:13:30', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    const countdown = wrapper.get('.payment-countdown')
    expect(countdown.text()).toBe('01:30')
    expect(countdown.classes()).toContain('is-urgent')
  })

  it('keeps the plain countdown style while more than two minutes are left', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.payment-countdown').text()).toBe('05:00')
    expect(wrapper.get('.payment-countdown').classes()).not.toContain('is-urgent')
  })

  it('hands the screen to the expired state when the countdown reaches zero (req 6.4)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:14:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.payment-countdown').classes()).toContain('is-urgent')
    expect(wrapper.find('form.payment-form').exists()).toBe(true)
    expect(wrapper.find('.reseat-link').exists()).toBe(false)

    await vi.advanceTimersByTimeAsync(60_000)

    expect(wrapper.find('.payment-headline').exists()).toBe(false)
    expect(wrapper.find('form.payment-form').exists()).toBe(false)
    expect(wrapper.get('.expired-message').text()).toBe('Payment window expired')
    expect(wrapper.get('.reseat-link').attributes('href')).toBe('/events/7/seats')
    expect(wrapper.get('.payment-announcement').text()).toBe('Payment window expired')
  })

  it('leads with the countdown and keeps the amount and the form at hand (req 6.2)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:14:30', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    const headline = wrapper.get('.payment-headline')
    expect(collapse(headline.text())).toBe('Reserved for you. Pay within 00:30 to keep your seats.')
    expect(normalize(wrapper.get('.booking-amount').text())).toBe('389,97 zł')
    expect(wrapper.find('form.payment-form').exists()).toBe(true)
  })

  it('announces only the last two minutes and the expiry, never every tick (N3)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.payment-announcement').text()).toBe('')
    expect(wrapper.get('.payment-countdown').attributes('aria-live')).toBe('off')

    await vi.advanceTimersByTimeAsync(3 * 60_000)
    expect(wrapper.get('.payment-announcement').text()).toBe('Under two minutes left to pay')

    await vi.advanceTimersByTimeAsync(60_000)
    expect(wrapper.get('.payment-announcement').text()).toBe('Under two minutes left to pay')

    await vi.advanceTimersByTimeAsync(60_001)
    expect(wrapper.get('.payment-announcement').text()).toBe('Payment window expired')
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

  it('links a confirmed reservation to its tickets page', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: paidBooking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.my-tickets-link').attributes('href')).toBe('/my-reservations/42/tickets')
  })

  it('offers no tickets link while the reservation still has to be paid', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.find('.my-tickets-link').exists()).toBe(false)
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
    expect(wrapper.find('.retry-button').exists()).toBe(false)
    expect(wrapper.find('.reservation-details').exists()).toBe(false)
    expect(wrapper.find('form.payment-form').exists()).toBe(false)
    expect(wrapper.find('button.cancel-booking').exists()).toBe(false)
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
    expect(wrapper.find('.retry-button').exists()).toBe(false)
    expect(wrapper.find('.reservation-details').exists()).toBe(false)
  })

  it('shows the availability message with a retry that loads the reservation again', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: [
        {
          status: 503,
          body: { title: 'Service Unavailable', detail: 'booking-service is down', status: 503 },
        },
        { status: 200, body: booking },
      ],
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe(
      'Reservation details are temporarily unavailable, please try again later',
    )
    expect(wrapper.get('.retry-button').text()).toBe('Try again')

    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(wrapper.find('.load-error').exists()).toBe(false)
    expect(wrapper.get('.event-name').text()).toBe('Jazz Evening')
    expect(
      fetchCalls().filter(
        (call) => `${(call[1] as RequestInit | undefined)?.method ?? 'GET'} ${String(call[0])}` === `GET ${BOOKING_PATH}`,
      ),
    ).toHaveLength(2)
  })

  it('still offers Try again when the retry runs into the same failure', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: {
        status: 503,
        body: { title: 'Service Unavailable', detail: 'booking-service is down', status: 503 },
      },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe(
      'Reservation details are temporarily unavailable, please try again later',
    )
    expect(wrapper.get('.retry-button').text()).toBe('Try again')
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

  it('counts the payment window down in UTC, not in the local zone', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:14:20', 'Pacific/Kiritimati')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    // The window closes at 10:15:00 UTC; the frozen instant is already 2025-07-21 locally there,
    // so reading the timestamp in the local zone would claim "expired" instead of 40 seconds left.
    expect(wrapper.get('.payment-countdown').text()).toBe('00:40')

    await vi.advanceTimersByTimeAsync(40_000)

    expect(wrapper.find('.payment-countdown').exists()).toBe(false)
    expect(wrapper.get('.expired-message').text()).toBe('Payment window expired')
  })

  it.each([['null', null], ['unparseable', 'sometime tomorrow']])(
    'renders the booking without a countdown when the expiry is %s',
    async (_case, expiresAt) => {
      await signInAtDetails()
      mockEndpoints({
        [`GET ${BOOKING_PATH}`]: { status: 200, body: { ...booking, expiresAt } },
        [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      })

      const wrapper = mountDetails()
      await flushPromises()

      expect(wrapper.get('.booking-id').text()).toBe('42')
      expect(wrapper.find('.payment-headline').exists()).toBe(false)
      expect(wrapper.find('.payment-countdown').exists()).toBe(false)
      expect(wrapper.find('.payment-expired').exists()).toBe(false)
      expect(wrapper.find('form.payment-form').exists()).toBe(true)
    },
  )

  it('falls back to the raw expiry when the payment window cannot be read', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: { ...booking, expiresAt: 'sometime tomorrow' } },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.find('.payment-countdown').exists()).toBe(false)
    expect(wrapper.get('.booking-expires').text()).toBe('sometime tomorrow')
  })

  it('pays with the card form and shows the reservation as CONFIRMED', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: [
        { status: 200, body: booking },
        { status: 200, body: paidBooking },
      ],
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: { status: 200, body: accepted },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, GOOD_CARD)

    expect(postedBodies(PAY_PATH)).toEqual([JSON.stringify(GOOD_CARD)])
    expect(wrapper.get('.booking-status').text()).toBe('Confirmed')
    expect(wrapper.get('.payment-confirmed').text()).toContain('card ending 1111')
    expect(wrapper.find('form.payment-form').exists()).toBe(false)
    expect(wrapper.find('.payment-countdown').exists()).toBe(false)
  })

  it('keeps the reservation on screen as CONFIRMED when the re-read after paying fails', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: [
        { status: 200, body: booking },
        {
          status: 404,
          body: { title: 'Not Found', detail: 'No reservation with id 42', status: 404 },
        },
      ],
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: { status: 200, body: accepted },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, GOOD_CARD)

    expect(wrapper.find('.load-error').exists()).toBe(false)
    expect(wrapper.get('.booking-id').text()).toBe('42')
    expect(wrapper.get('.booking-status').text()).toBe('Confirmed')
    expect(wrapper.find('form.payment-form').exists()).toBe(false)
  })

  it('ignores a stale pending answer after an accepted payment instead of offering the form again', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: [
        { status: 200, body: booking },
        { status: 200, body: booking },
      ],
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: { status: 200, body: accepted },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, GOOD_CARD)

    expect(wrapper.get('.booking-status').text()).toBe('Confirmed')
    expect(wrapper.find('form.payment-form').exists()).toBe(false)
    expect(wrapper.find('.payment-countdown').exists()).toBe(false)
    expect(postedBodies(PAY_PATH)).toHaveLength(1)
  })

  it('posts once when pay is pressed while the answer is outstanding', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    const gate: { release: ((response: Response) => void) | null } = { release: null }
    vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const key = `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`
      if (key === `POST ${PAY_PATH}`) {
        return new Promise<Response>((resolve) => {
          gate.release = resolve
        })
      }
      const body = key === `GET ${BOOKING_PATH}` ? booking : event
      return Promise.resolve(asResponse(200, body))
    })

    const wrapper = mountDetails()
    await flushPromises()

    await wrapper.get('input[name="cardNumber"]').setValue(GOOD_CARD.cardNumber)
    await wrapper.get('input[name="holderName"]').setValue(GOOD_CARD.holderName)
    await wrapper.get('input[name="expiry"]').setValue(GOOD_CARD.expiry)
    await wrapper.get('input[name="cvv"]').setValue(GOOD_CARD.cvv)
    await wrapper.get('form.payment-form').trigger('submit')
    await wrapper.get('form.payment-form').trigger('submit')

    expect(postedBodies(PAY_PATH)).toHaveLength(1)
    expect(wrapper.get('button.pay').attributes('disabled')).toBeDefined()
    expect(wrapper.get('button.pay').text()).toBe('Paying...')

    gate.release?.(asResponse(200, accepted))
    for (let attempt = 0; attempt < 3; attempt += 1) {
      await flushPromises()
    }

    expect(postedBodies(PAY_PATH)).toHaveLength(1)
    expect(wrapper.get('.booking-status').text()).toBe('Confirmed')
  })

  it('shows the service problem text when the window closed in the meantime (409)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: {
        status: 409,
        body: { title: 'Conflict', detail: 'Reservation 42 is already paid or expired', status: 409 },
      },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, GOOD_CARD)

    expect(wrapper.get('.payment-error').text()).toBe('Reservation 42 is already paid or expired')
    expect(wrapper.get('.booking-status').text()).toBe('Awaiting payment')
    expect(wrapper.find('form.payment-form').exists()).toBe(true)
  })

  it('shows the decline reason, keeps the form and pays on the next attempt', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: [
        { status: 200, body: booking },
        { status: 200, body: paidBooking },
      ],
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: [
        { status: 200, body: declined },
        { status: 200, body: accepted },
      ],
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, DECLINE_CARD)

    expect(wrapper.get('.payment-error').text()).toBe('The card was declined by the issuing bank')
    expect(wrapper.get('.booking-status').text()).toBe('Awaiting payment')
    expect(wrapper.find('form.payment-form').exists()).toBe(true)
    expect(wrapper.find('.payment-confirmed').exists()).toBe(false)

    await payWith(wrapper, GOOD_CARD)

    expect(postedBodies(PAY_PATH)).toEqual([JSON.stringify(DECLINE_CARD), JSON.stringify(GOOD_CARD)])
    expect(wrapper.find('.payment-error').exists()).toBe(false)
    expect(wrapper.get('.booking-status').text()).toBe('Confirmed')
  })

  it('refuses an empty card form without asking the service', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: { status: 200, body: accepted },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await submitEmptyForm(wrapper)

    expect(wrapper.findAll('.field-error')).toHaveLength(4)
    expect(postedBodies(PAY_PATH)).toHaveLength(0)
  })

  it('reports the availability message when the payment service is unreachable', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: {
        status: 503,
        body: { title: 'Service Unavailable', detail: 'payment gateway is down', status: 503 },
      },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, GOOD_CARD)

    expect(wrapper.get('.payment-error').text()).toBe('Payments are temporarily unavailable')
    expect(wrapper.find('form.payment-form').exists()).toBe(true)
  })

  it('groups the card number into 4-4-4-4 blocks while typing (req 7.3)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    const cardNumber = wrapper.get<HTMLInputElement>('input[name="cardNumber"]')
    await cardNumber.setValue('4242')
    expect(cardNumber.element.value).toBe('4242')

    await cardNumber.setValue('42424242')
    expect(cardNumber.element.value).toBe('4242 4242')

    await cardNumber.setValue('4242424242421111')
    expect(cardNumber.element.value).toBe('4242 4242 4242 1111')
  })

  it('regroups a pasted number that already carries dashes and spaces (req 7.3)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    const cardNumber = wrapper.get<HTMLInputElement>('input[name="cardNumber"]')
    await cardNumber.setValue('4242-4242 4242/1111')

    expect(cardNumber.element.value).toBe('4242 4242 4242 1111')
  })

  it('submits the card number as plain digits - same payload as before the grouping existed (req 7.3, N2)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: [
        { status: 200, body: booking },
        { status: 200, body: paidBooking },
      ],
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: { status: 200, body: accepted },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, GOOD_CARD)

    expect(postedBodies(PAY_PATH)).toEqual([JSON.stringify(GOOD_CARD)])
    expect(JSON.parse(postedBodies(PAY_PATH)[0]).cardNumber).toBe('4242424242421111')
  })

  it('lays the card form out with expiry and CVV side by side and the CVV masked (req 7.3)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    const row = wrapper.get('.card-row')
    expect(row.find('input[name="expiry"]').exists()).toBe(true)
    expect(row.find('input[name="cvv"]').exists()).toBe(true)
    expect(row.find('input[name="cardNumber"]').exists()).toBe(false)
    expect(row.find('input[name="holderName"]').exists()).toBe(false)
    expect(wrapper.get('input[name="cvv"]').attributes('type')).toBe('password')
  })

  it('keeps every typed value and shows the decline reason as an inline alert above the fields (req 7.4)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: { status: 200, body: declined },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, DECLINE_CARD)

    const alert = wrapper.get('form.payment-form .payment-error')
    expect(alert.attributes('role')).toBe('alert')
    expect(alert.text()).toBe('The card was declined by the issuing bank')

    expect(wrapper.get<HTMLInputElement>('input[name="cardNumber"]').element.value).toBe('4242 4242 4242 0002')
    expect(wrapper.get<HTMLInputElement>('input[name="holderName"]').element.value).toBe('Ada Lovelace')
    expect(wrapper.get<HTMLInputElement>('input[name="expiry"]').element.value).toBe('12/30')
    expect(wrapper.get<HTMLInputElement>('input[name="cvv"]').element.value).toBe('123')
  })

  it('stamps the ticket and links to the tickets page on an accepted payment (req 7.5)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: [
        { status: 200, body: booking },
        { status: 200, body: paidBooking },
      ],
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: { status: 200, body: accepted },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, GOOD_CARD)

    expect(wrapper.get('[data-testid="ticket-stub"]').classes()).toContain('is-paid')
    const stamp = wrapper.get('.paid-stamp')
    expect(stamp.text()).toBe('Paid')
    expect(stamp.attributes('aria-hidden')).toBe('true')
    expect(wrapper.get('.payment-confirmed').attributes('role')).toBe('status')
    expect(wrapper.get('.my-tickets-link').attributes('href')).toBe('/my-reservations/42/tickets')
  })

  it('moves the confirmation and the tickets link to the top of the content on an accepted payment (req 6.5)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: [
        { status: 200, body: booking },
        { status: 200, body: paidBooking },
      ],
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: { status: 200, body: accepted },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, GOOD_CARD)

    const success = wrapper.get('.payment-success')
    const rendered = wrapper.html()
    expect(rendered.indexOf('class="payment-success"')).toBeLessThan(
      rendered.indexOf('reservation-ticket'),
    )
    expect(success.find('.payment-confirmed').exists()).toBe(true)
    expect(success.get('.my-tickets-link').attributes('href')).toBe('/my-reservations/42/tickets')
    expect(wrapper.findAll('.my-tickets-link')).toHaveLength(1)
    expect(success.attributes('tabindex')).toBe('-1')
  })

  it('scrolls the confirmation into view and focuses it after paying (req 6.5)', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: [
        { status: 200, body: booking },
        { status: 200, body: paidBooking },
      ],
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${PAY_PATH}`]: { status: 200, body: accepted },
    })

    const wrapper = mountDetails()
    await flushPromises()

    await payWith(wrapper, GOOD_CARD)

    expect(scrolledIntoView).toHaveBeenCalledTimes(1)
    expect(document.activeElement).toBe(wrapper.get('.payment-success').element)
  })

  it('shows a pre-confirmed reservation as a finished ticket without the stamping moment', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: paidBooking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('[data-testid="ticket-stub"]').classes()).not.toContain('is-paid')
    expect(wrapper.find('.paid-stamp').exists()).toBe(false)
    expect(wrapper.get('.my-tickets-link').attributes('href')).toBe('/my-reservations/42/tickets')
  })

  it('animates the success moment at most 1.5s and renders it instantly under reduced motion (req 7.5)', () => {
    const styles = stylesOf(viewSource)
    const animations = timedDeclarations(styles, 'animation')
    expect(animations.length).toBeGreaterThanOrEqual(2)

    // Only the dedicated 1.5s payment token drives the moment - no literal or longer durations,
    // and no delay that would push the total beyond it.
    expect(declarationsWithLiteralDuration(styles, 'animation')).toEqual([])
    expect(declarationsWithDelay(styles)).toEqual([])
    for (const declaration of animations) {
      expect(declaration).toContain('var(--motion-payment-success)')
    }

    // Reduced motion shows a finished ticket, not a card caught mid-stamp.
    expect(hasInstantChangeFallback(styles)).toBe(true)
    expect(reducedMotionBlocks(styles)[0]).toContain('animation: none;')
  })

  it('asks for confirmation before cancelling and then shows CANCELLED', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: paidBooking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${CANCEL_PATH}`]: { status: 200, body: cancelledBooking },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.find('form.payment-form').exists()).toBe(false)
    await wrapper.get('button.cancel-booking').trigger('click')

    expect(wrapper.find('.cancel-booking-dialog').exists()).toBe(true)
    expect(wrapper.get('[role="dialog"]').attributes('aria-modal')).toBe('true')
    expect(wrapper.get('.cancel-summary').text()).toContain(formatPln(paidBooking.amount))
    expect(postedBodies(CANCEL_PATH)).toHaveLength(0)

    await wrapper.get('.cancel-booking-dialog button.confirm').trigger('click')
    await flushPromises()

    expect(postedBodies(CANCEL_PATH)).toHaveLength(1)
    expect(wrapper.find('.cancel-booking-dialog').exists()).toBe(false)
    expect(wrapper.get('.booking-status').text()).toBe('Cancelled')
    expect(wrapper.find('button.cancel-booking').exists()).toBe(false)
    expect(wrapper.get('.cancel-result').text()).toBe(
      'Reservation cancelled',
    )
  })

  it('leaves the reservation untouched when the confirmation is dismissed', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:10:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${CANCEL_PATH}`]: { status: 200, body: cancelledBooking },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.find('button.cancel-booking').exists()).toBe(true)
    await wrapper.get('button.cancel-booking').trigger('click')
    await wrapper.get('.cancel-booking-dialog button.dismiss').trigger('click')
    await flushPromises()

    expect(postedBodies(CANCEL_PATH)).toHaveLength(0)
    expect(wrapper.find('.cancel-booking-dialog').exists()).toBe(false)
    expect(wrapper.get('.booking-status').text()).toBe('Awaiting payment')
    expect(wrapper.find('form.payment-form').exists()).toBe(true)
  })

  it('cancels an unpaid reservation and drops the card form and the countdown with it', async () => {
    await signInAtDetails()
    freezeAt('2025-07-20T10:14:00', 'Europe/Warsaw')
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: booking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${CANCEL_PATH}`]: { status: 200, body: cancelledBooking },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.payment-countdown').text()).toBe('01:00')

    await wrapper.get('button.cancel-booking').trigger('click')
    await wrapper.get('.cancel-booking-dialog button.confirm').trigger('click')
    await vi.advanceTimersByTimeAsync(2_000)

    expect(postedBodies(CANCEL_PATH)).toHaveLength(1)
    expect(wrapper.get('.booking-status').text()).toBe('Cancelled')
    expect(wrapper.find('.payment-countdown').exists()).toBe(false)
    expect(wrapper.find('form.payment-form').exists()).toBe(false)
    expect(wrapper.find('button.cancel-booking').exists()).toBe(false)
  })

  it.each([['CANCELLED', cancelledBooking, false], ['EXPIRED', expiredBooking, true]] as const)(
    'offers neither a card form nor a cancel button for a %s reservation and shows the expiry in words',
    async (_status, stored, seatMapOffered) => {
      await signInAtDetails()
      mockEndpoints({
        [`GET ${BOOKING_PATH}`]: { status: 200, body: stored },
        [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      })

      const wrapper = mountDetails()
      await flushPromises()

      expect(wrapper.find('form.payment-form').exists()).toBe(false)
      expect(wrapper.find('button.cancel-booking').exists()).toBe(false)
      expect(wrapper.find('.payment-countdown').exists()).toBe(false)
      expect(wrapper.find('.payment-headline').exists()).toBe(false)
      expect(wrapper.get('.booking-expires').text()).toBe('Sun, 20 July 2025 · 10:15')
      expect(wrapper.find('.reseat-link').exists()).toBe(seatMapOffered)
    },
  )

  it('sends a reservation the server already expired back to the seat map of that event', async () => {
    await signInAtDetails()
    mockEndpoints({
      [`GET ${BOOKING_PATH}`]: { status: 200, body: expiredBooking },
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
    })

    const wrapper = mountDetails()
    await flushPromises()

    expect(wrapper.get('.expired-message').text()).toBe('Payment window expired')
    expect(wrapper.get('.reseat-link').attributes('href')).toBe('/events/7/seats')
    expect(wrapper.find('form.payment-form').exists()).toBe(false)
    expect(wrapper.find('.payment-headline').exists()).toBe(false)
  })
})
