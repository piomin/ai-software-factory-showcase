import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'

import BookEvent from './BookEvent.vue'
import { router, setupUnauthorizedRedirect } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { Booking } from '../api/bookings'
import type { Event } from '../api/events'
// The login screen the 401 bounce redirects to is code-split (N5) and a vitest worker cannot fetch a
// lazy chunk mid-test, so the redirect asserted below would never finish; caching it here keeps the
// test honest - production still ships LoginView as its own chunk.
import '../views/LoginView.vue'

const TOKEN_KEY = 'auth.token'
const EVENT_PATH = '/api/events/7'
const BOOKINGS_PATH = '/api/bookings'

const event: Event = {
  id: 7,
  name: 'Jazz Evening',
  venue: 'Blue Note Club',
  city: 'Gdansk',
  description: 'An evening of jazz.',
  date: '2025-07-20',
  status: 'PUBLISHED',
  availableTickets: 200,
  price: 129.99,
}

const pending: Booking = {
  id: 42,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 3,
  status: 'PENDING_PAYMENT',
  amount: 389.97,
  expiresAt: '2025-07-20T10:15:00',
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
 * Stubs `fetch` per `<METHOD> <path>`; anything unexpected answers 404 so mistakes stay visible. A
 * list of replies is consumed call by call (the last one repeats) so a retry can answer differently.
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
    return asResponse(reply?.status ?? 404, reply?.body ?? { title: 'Not Found', detail: `Unexpected call ${key}` })
  })
}

function requestedCalls(): string[] {
  return vi.mocked(globalThis.fetch).mock.calls.map(
    (call) => `${(call[1]?.method ?? 'GET').toUpperCase()} ${String(call[0])}`,
  )
}

function bodyOf(method: string, path: string): Record<string, unknown> {
  const call = vi
    .mocked(globalThis.fetch)
    .mock.calls.find(([input, init]) => String(input) === path && (init?.method ?? 'GET').toUpperCase() === method)
  if (call === undefined) {
    throw new Error(`No ${method} ${path} call recorded`)
  }
  return JSON.parse(String((call[1] as RequestInit).body)) as Record<string, unknown>
}

function headerOf(method: string, path: string, header: string): string | null {
  const call = vi
    .mocked(globalThis.fetch)
    .mock.calls.find(([input, init]) => String(input) === path && (init?.method ?? 'GET').toUpperCase() === method)
  if (call === undefined) {
    throw new Error(`No ${method} ${path} call recorded`)
  }
  return new Headers((call[1] as RequestInit).headers).get(header)
}

async function signInAtBookEvent(): Promise<void> {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-signed-in')
  resetAuth()
  setupUnauthorizedRedirect()
  await router.replace('/book/7')
}

/** The number field's current content; `get` types the element as a plain Element. */
function ticketValue(wrapper: ReturnType<typeof mountBookEvent>): string {
  return (wrapper.get('#tickets').element as HTMLInputElement).value
}

function mountBookEvent() {
  return mount(BookEvent, { global: { plugins: [router] } })
}

/**
 * Blocks the real navigation to the code-split payment screen (N5) so its lazy chunk is never fetched
 * mid-test; the returned spy still records the `router.replace` call the component makes on success.
 */
function stubRouterReplace() {
  return vi.spyOn(router, 'replace').mockResolvedValue(undefined)
}

const normalize = (text: string) => text.replace(/\u00A0/g, ' ')

describe('BookEvent', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    setupUnauthorizedRedirect()
    await router.replace('/')
  })

  it('shows the summary of the event being booked', async () => {
    await signInAtBookEvent()
    mockEndpoints({ [`GET ${EVENT_PATH}`]: { status: 200, body: event } })

    const wrapper = mountBookEvent()
    await flushPromises()

    expect(wrapper.get('.event-summary .event-name').text()).toBe('Jazz Evening')
    expect(wrapper.get('.event-summary .event-venue').text()).toBe('Blue Note Club')
    expect(wrapper.get('.event-summary .event-date').text()).toBe('2025-07-20')
    expect(normalize(wrapper.get('.event-summary .event-price').text())).toBe('129,99 zł')
  })

  it('shows the availability message with a retry that loads the event again', async () => {
    await signInAtBookEvent()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: [
        { status: 503, body: { title: 'Service Unavailable', detail: 'event-service is down', status: 503 } },
        { status: 200, body: event },
      ],
    })

    const wrapper = mountBookEvent()
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe(
      'Event details are temporarily unavailable, please try again later',
    )
    expect(wrapper.find('.booking-form').exists()).toBe(false)

    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(wrapper.find('.load-error').exists()).toBe(false)
    expect(wrapper.find('.booking-form').exists()).toBe(true)
    expect(requestedCalls().filter((call) => call === `GET ${EVENT_PATH}`)).toHaveLength(2)
  })

  it('still offers Try again when the retry runs into the same failure', async () => {
    await signInAtBookEvent()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: {
        status: 503,
        body: { title: 'Service Unavailable', detail: 'event-service is down', status: 503 },
      },
    })

    const wrapper = mountBookEvent()
    await flushPromises()

    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe(
      'Event details are temporarily unavailable, please try again later',
    )
    expect(wrapper.get('.retry-button').text()).toBe('Try again')
    expect(requestedCalls().filter((call) => call === `GET ${EVENT_PATH}`)).toHaveLength(2)
  })

  it('names the waiting booking on its confirm button while the answer is outstanding', async () => {
    await signInAtBookEvent()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${BOOKINGS_PATH}`]: { status: 201, body: pending },
    })
    stubRouterReplace()

    let settleBooking!: (response: Response) => void
    const outstanding = new Promise<Response>((resolve) => {
      settleBooking = resolve
    })
    vi.mocked(globalThis.fetch).mockImplementation(async (input, init) => {
      const method = (init?.method ?? 'GET').toUpperCase()
      if (method === 'POST' && String(input) === BOOKINGS_PATH) {
        return outstanding
      }
      return asResponse(200, event)
    })

    const wrapper = mountBookEvent()
    await flushPromises()

    await wrapper.get('form.booking-form').trigger('submit')
    await nextTick()

    const confirm = wrapper.get('button.confirm')
    expect(confirm.text()).toBe('Booking...')
    expect(confirm.attributes('disabled')).toBeDefined()
    expect(confirm.attributes('aria-busy')).toBe('true')

    settleBooking(asResponse(201, pending))
    await flushPromises()
    await flushPromises()

    expect(wrapper.get('button.confirm').text()).toBe('Book')
  })

  it('goes straight to the payment screen when the ticket booking succeeds (6.1)', async () => {
    await signInAtBookEvent()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${BOOKINGS_PATH}`]: { status: 201, body: pending },
    })

    const wrapper = mountBookEvent()
    await flushPromises()

    const replace = stubRouterReplace()
    await wrapper.get('#tickets').setValue('3')
    await wrapper.get('form.booking-form').trigger('submit')
    await flushPromises()

    expect(replace).toHaveBeenCalledWith({ name: 'booking-details', params: { id: 42 } })
    expect(wrapper.text()).not.toContain('Reservation placed')
    expect(wrapper.find('.confirmation').exists()).toBe(false)
    expect(wrapper.find('.reservation-link').exists()).toBe(false)
  })

  it('posts only the event and the ticket count, with the Bearer token of the customer', async () => {
    await signInAtBookEvent()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${BOOKINGS_PATH}`]: { status: 201, body: pending },
    })

    const wrapper = mountBookEvent()
    await flushPromises()

    const replace = stubRouterReplace()
    await wrapper.get('#tickets').setValue('2')
    await wrapper.get('form.booking-form').trigger('submit')
    await flushPromises()

    expect(bodyOf('POST', BOOKINGS_PATH)).toEqual({ eventId: 7, tickets: 2 })
    expect(bodyOf('POST', BOOKINGS_PATH)).not.toHaveProperty('customerName')
    expect(headerOf('POST', BOOKINGS_PATH, 'Authorization')).toBe('Bearer jwt-signed-in')
    expect(replace).toHaveBeenCalledWith({ name: 'booking-details', params: { id: 42 } })
  })

  it('refuses an out-of-range ticket count without calling the booking endpoint', async () => {
    await signInAtBookEvent()
    mockEndpoints({ [`GET ${EVENT_PATH}`]: { status: 200, body: event } })

    const wrapper = mountBookEvent()
    await flushPromises()
    const replace = stubRouterReplace()
    vi.mocked(globalThis.fetch).mockClear()

    await wrapper.get('#tickets').setValue('11')
    await wrapper.get('form.booking-form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.tickets-error').text()).toBe('Choose between 1 and 10 tickets')
    expect(vi.mocked(globalThis.fetch)).not.toHaveBeenCalled()
    expect(replace).not.toHaveBeenCalled()
    expect(wrapper.find('.confirmation').exists()).toBe(false)
  })

  it('refuses a blank ticket count without calling the booking endpoint', async () => {
    await signInAtBookEvent()
    mockEndpoints({ [`GET ${EVENT_PATH}`]: { status: 200, body: event } })

    const wrapper = mountBookEvent()
    await flushPromises()
    const replace = stubRouterReplace()
    vi.mocked(globalThis.fetch).mockClear()

    await wrapper.get('#tickets').setValue('')
    await wrapper.get('form.booking-form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.tickets-error').text()).toBe('Choose between 1 and 10 tickets')
    expect(vi.mocked(globalThis.fetch)).not.toHaveBeenCalled()
    expect(replace).not.toHaveBeenCalled()
  })

  it('shows the server detail when the seats are already taken', async () => {
    await signInAtBookEvent()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${BOOKINGS_PATH}`]: {
        status: 409,
        body: { title: 'Conflict', detail: 'Only 2 tickets left for this event', status: 409 },
      },
    })

    const wrapper = mountBookEvent()
    await flushPromises()

    const replace = stubRouterReplace()
    await wrapper.get('#tickets').setValue('5')
    await wrapper.get('form.booking-form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.submit-error').text()).toBe('Only 2 tickets left for this event')
    expect(replace).not.toHaveBeenCalled()
    expect(wrapper.find('.confirmation').exists()).toBe(false)
  })

  it('sends a visitor back to the login screen when the booking call answers 401 (6.5)', async () => {
    await signInAtBookEvent()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: { status: 200, body: event },
      [`POST ${BOOKINGS_PATH}`]: {
        status: 401,
        body: { title: 'Unauthorized', detail: 'Token expired', status: 401 },
      },
    })

    const wrapper = mountBookEvent()
    await flushPromises()

    await wrapper.get('#tickets').setValue('2')
    await wrapper.get('form.booking-form').trigger('submit')
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/book/7')
    expect(wrapper.find('.confirmation').exists()).toBe(false)
  })

  describe('quantity stepper and pre-confirm total (issue #296)', () => {
    async function mountWithEvent() {
      await signInAtBookEvent()
      mockEndpoints({ [`GET ${EVENT_PATH}`]: { status: 200, body: event } })
      const wrapper = mountBookEvent()
      await flushPromises()
      return wrapper
    }

    it('steps the count up and down and keeps the number field in sync', async () => {
      const wrapper = await mountWithEvent()

      expect(ticketValue(wrapper)).toBe('1')
      expect(wrapper.get('button.step-decrease').attributes('disabled')).toBeDefined()

      await wrapper.get('button.step-increase').trigger('click')
      await wrapper.get('button.step-increase').trigger('click')
      await flushPromises()

      expect(ticketValue(wrapper)).toBe('3')
      expect(wrapper.get('button.step-decrease').attributes('disabled')).toBeUndefined()
    })

    it('never leaves 1-10: the buttons switch off at the bounds and a typed 11 is stepped back to 10', async () => {
      const wrapper = await mountWithEvent()

      await wrapper.get('#tickets').setValue('10')
      expect(wrapper.get('button.step-increase').attributes('disabled')).toBeDefined()
      await wrapper.get('button.step-increase').trigger('click')
      await flushPromises()
      expect(ticketValue(wrapper)).toBe('10')

      await wrapper.get('#tickets').setValue('11')
      expect(wrapper.get('button.step-increase').attributes('disabled')).toBeDefined()
      await wrapper.get('button.step-decrease').trigger('click')
      await flushPromises()
      expect(ticketValue(wrapper)).toBe('10')

      await wrapper.get('#tickets').setValue('1')
      expect(wrapper.get('button.step-decrease').attributes('disabled')).toBeDefined()
    })

    it('shows the total before confirming and hides it while the count is unusable', async () => {
      const wrapper = await mountWithEvent()

      expect(normalize(wrapper.get('.form-total').text())).toBe('Total: 129,99 z\u0142')

      await wrapper.get('#tickets').setValue('5')
      expect(normalize(wrapper.get('.form-total').text())).toBe('Total: 649,95 z\u0142')

      await wrapper.get('#tickets').setValue('')
      expect(wrapper.find('.form-total').exists()).toBe(false)

      await wrapper.get('#tickets').setValue('11')
      expect(wrapper.find('.form-total').exists()).toBe(false)
    })

    it('clears the range error as soon as the stepper brings the count back into range', async () => {
      const wrapper = await mountWithEvent()
      vi.mocked(globalThis.fetch).mockClear()

      await wrapper.get('#tickets').setValue('11')
      await wrapper.get('form.booking-form').trigger('submit')
      await flushPromises()
      expect(wrapper.get('.tickets-error').text()).toBe('Choose between 1 and 10 tickets')

      await wrapper.get('button.step-decrease').trigger('click')
      await flushPromises()

      expect(wrapper.find('.tickets-error').exists()).toBe(false)
      expect(ticketValue(wrapper)).toBe('10')
      expect(normalize(wrapper.get('.form-total').text())).toContain('299,90 z\u0142')
    })

    it('books the stepped count and heads straight to the payment screen', async () => {
      await signInAtBookEvent()
      mockEndpoints({
        [`GET ${EVENT_PATH}`]: { status: 200, body: event },
        [`POST ${BOOKINGS_PATH}`]: { status: 201, body: pending },
      })

      const wrapper = mountBookEvent()
      await flushPromises()

      await wrapper.get('button.step-increase').trigger('click')
      await wrapper.get('button.step-increase').trigger('click')
      const replace = stubRouterReplace()
      await wrapper.get('form.booking-form').trigger('submit')
      await flushPromises()

      expect(bodyOf('POST', BOOKINGS_PATH)).toEqual({ eventId: 7, tickets: 3 })
      expect(replace).toHaveBeenCalledWith({ name: 'booking-details', params: { id: 42 } })
      expect(wrapper.text()).not.toContain('Reservation placed')
    })
  })

  describe('availability clamp, flow name and cross-link (issue #319)', () => {
    async function mountWithAvailability(overrides: Partial<Event> = {}) {
      await signInAtBookEvent()
      mockEndpoints({ [`GET ${EVENT_PATH}`]: { status: 200, body: { ...event, ...overrides } } })
      const wrapper = mountBookEvent()
      await flushPromises()
      return wrapper
    }

    it('renames the flow and links to the seat map', async () => {
      const wrapper = await mountWithAvailability()

      expect(wrapper.get('h2').text()).toBe('Book without choosing seats')
      const link = wrapper.get('.seat-map-link')
      expect(link.text()).toBe('Choose seats')
      expect(link.attributes('href')).toBe('/events/7/seats')
    })

    it('caps the plus button at the remaining availability and names the reason', async () => {
      const wrapper = await mountWithAvailability({ availableTickets: 3 })

      await wrapper.get('button.step-increase').trigger('click')
      await wrapper.get('button.step-increase').trigger('click')
      await flushPromises()

      expect(ticketValue(wrapper)).toBe('3')
      expect(wrapper.get('button.step-increase').attributes('disabled')).toBeDefined()
      expect(wrapper.get('.availability-reason').text()).toBe('Only 3 tickets left')
      expect(normalize(wrapper.get('.form-total').text())).toBe('Total: 389,97 z\u0142')
    })

    it('steps a typed over-count down to the availability cap and says why', async () => {
      const wrapper = await mountWithAvailability({ availableTickets: 3 })

      await wrapper.get('#tickets').setValue('9')
      await wrapper.get('button.step-decrease').trigger('click')
      await flushPromises()

      expect(ticketValue(wrapper)).toBe('3')
      expect(wrapper.get('.tickets-error').text()).toBe('Only 3 tickets left')
      expect(normalize(wrapper.get('.form-total').text())).toBe('Total: 389,97 z\u0142')
    })

    it('refuses a typed count above availability and states the reason instead of the range', async () => {
      const wrapper = await mountWithAvailability({ availableTickets: 3 })
      const replace = stubRouterReplace()
      vi.mocked(globalThis.fetch).mockClear()

      await wrapper.get('#tickets').setValue('5')
      await wrapper.get('form.booking-form').trigger('submit')
      await flushPromises()

      expect(wrapper.get('.tickets-error').text()).toBe('Only 3 tickets left')
      expect(wrapper.find('.form-total').exists()).toBe(false)
      expect(vi.mocked(globalThis.fetch)).not.toHaveBeenCalled()
      expect(replace).not.toHaveBeenCalled()
    })

    it('updates the total with every change as count x price', async () => {
      const wrapper = await mountWithAvailability({ availableTickets: 6 })

      expect(normalize(wrapper.get('.form-total').text())).toBe('Total: 129,99 z\u0142')

      await wrapper.get('button.step-increase').trigger('click')
      await wrapper.get('button.step-increase').trigger('click')
      await flushPromises()
      expect(normalize(wrapper.get('.form-total').text())).toBe('Total: 389,97 z\u0142')

      await wrapper.get('#tickets').setValue('6')
      expect(normalize(wrapper.get('.form-total').text())).toBe('Total: 779,94 z\u0142')

      await wrapper.get('button.step-decrease').trigger('click')
      await flushPromises()
      expect(normalize(wrapper.get('.form-total').text())).toBe('Total: 649,95 z\u0142')
    })

    it('refuses a typed 0 with the range message and no booking call', async () => {
      const wrapper = await mountWithAvailability()
      const replace = stubRouterReplace()
      vi.mocked(globalThis.fetch).mockClear()

      await wrapper.get('#tickets').setValue('0')
      await wrapper.get('form.booking-form').trigger('submit')
      await flushPromises()

      expect(wrapper.get('.tickets-error').text()).toBe('Choose between 1 and 10 tickets')
      expect(vi.mocked(globalThis.fetch)).not.toHaveBeenCalled()
      expect(replace).not.toHaveBeenCalled()
    })

    it('disables the confirm button with a visible reason when the event is sold out', async () => {
      const wrapper = await mountWithAvailability({ availableTickets: 0 })
      const replace = stubRouterReplace()

      expect(wrapper.get('button.confirm').attributes('disabled')).toBeDefined()
      expect(wrapper.get('.availability-reason').text()).toBe('This event is sold out')
      expect(wrapper.find('.form-total').exists()).toBe(false)
      expect(wrapper.get('button.step-increase').attributes('disabled')).toBeDefined()

      vi.mocked(globalThis.fetch).mockClear()
      await wrapper.get('form.booking-form').trigger('submit')
      await flushPromises()

      expect(vi.mocked(globalThis.fetch)).not.toHaveBeenCalled()
      expect(replace).not.toHaveBeenCalled()
    })
  })
})
