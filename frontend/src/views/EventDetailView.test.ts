import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import EventDetailView from './EventDetailView.vue'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { Event } from '../api/events'

const EVENT_PATH = '/api/events/7'
const EVENT_UNAVAILABLE = 'Event details are temporarily unavailable, please try again later'

function publishedEvent(overrides: Partial<Event> = {}): Event {
  return {
    id: 7,
    name: 'Jazz Evening',
    venue: 'Blue Note Club',
    city: 'Warsaw',
    description: 'An evening of modern jazz with the Marta Sanchez Quartet.',
    date: '2026-06-15',
    status: 'PUBLISHED',
    availableTickets: 240,
    price: 120,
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

/** The page is public: every mount happens as a signed-out visitor. */
async function visitAsGuest(): Promise<void> {
  sessionStorage.clear()
  resetAuth()
  await router.replace('/events/7')
}

function mountDetail(): VueWrapper {
  const wrapper = mount(EventDetailView, { global: { plugins: [router] } })
  mounted.push(wrapper)
  return wrapper
}

async function mountLoaded(body: unknown): Promise<VueWrapper> {
  await visitAsGuest()
  mockEndpoints({ [`GET ${EVENT_PATH}`]: { status: 200, body } })
  const wrapper = mountDetail()
  await flushPromises()
  return wrapper
}

describe('EventDetailView', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    await router.replace('/')
  })

  afterEach(() => {
    for (const wrapper of mounted.splice(0)) {
      wrapper.unmount()
    }
  })

  it('shows the loading state until the event arrives', async () => {
    await visitAsGuest()
    mockEndpoints({})
    const wrapper = mountDetail()

    expect(wrapper.find('.loading-skeleton').exists()).toBe(true)
    expect(wrapper.find('.event-name').exists()).toBe(false)

    await flushPromises()
    expect(wrapper.find('.loading-skeleton').exists()).toBe(false)
  })

  it('renders every field to a signed-out visitor with one catalogue call', async () => {
    const wrapper = await mountLoaded(publishedEvent())

    expect(wrapper.get('.event-name').text()).toBe('Jazz Evening')
    expect(wrapper.get('.event-date').text()).toBe('Mon, 15 June 2026')
    expect(wrapper.get('.event-venue').text()).toBe('Blue Note Club')
    expect(wrapper.get('.event-city').text()).toBe('Warsaw')
    expect(wrapper.get('.event-description').text()).toBe(
      'An evening of modern jazz with the Marta Sanchez Quartet.',
    )
    expect(wrapper.get('.event-price').text()).toBe('120,00 zł per ticket')
    expect(wrapper.get('.event-availability').text()).toBe('240 tickets available')
    expect(wrapper.find('[data-testid="event-poster"]').exists()).toBe(true)

    const fetchMock = globalThis.fetch as unknown as ReturnType<typeof vi.fn>
    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(fetchMock.mock.calls[0][0]).toBe(EVENT_PATH)
  })

  it('links both booking entries to the auth-guarded routes', async () => {
    const wrapper = await mountLoaded(publishedEvent())

    expect(wrapper.get('.book-seats-link').attributes('href')).toBe('/events/7/seats')
    expect(wrapper.get('.book-count-link').attributes('href')).toBe('/book/7')
  })

  it('keeps price and the main action in a sticky booking bar', async () => {
    const wrapper = await mountLoaded(publishedEvent())

    const bar = wrapper.get('[data-testid="booking-bar"]')
    expect(bar.get('.booking-bar-price').text()).toBe('120,00 zł')
    expect(bar.get('.booking-bar-action').attributes('href')).toBe('/events/7/seats')
  })

  it('omits a blank city and description without breaking the layout', async () => {
    const wrapper = await mountLoaded(publishedEvent({ city: '   ', description: '' }))

    expect(wrapper.find('.event-city').exists()).toBe(false)
    expect(wrapper.find('.event-description').exists()).toBe(false)
    expect(wrapper.get('.event-name').text()).toBe('Jazz Evening')
    expect(wrapper.get('.event-venue').text()).toBe('Blue Note Club')
  })

  it('reads a sold-out event instead of a negative or zero count', async () => {
    const wrapper = await mountLoaded(publishedEvent({ availableTickets: 0 }))

    expect(wrapper.get('.event-availability').text()).toBe('Sold out')

    await wrapper.unmount()
    const single = await mountLoaded(publishedEvent({ availableTickets: 1 }))
    expect(single.get('.event-availability').text()).toBe('1 ticket available')
  })

  it('renders the not-found state for an unknown or unpublished event, with no booking entries', async () => {
    await visitAsGuest()
    mockEndpoints({
      [`GET ${EVENT_PATH}`]: {
        status: 404,
        body: { title: 'Event Not Found', detail: 'No event 7', status: 404 },
      },
    })

    const wrapper = mountDetail()
    await flushPromises()

    const notFound = wrapper.get('[data-testid="event-not-found"]')
    expect(notFound.text()).toContain('Event not found')
    expect(wrapper.find('.event-name').exists()).toBe(false)
    expect(wrapper.find('.book-seats-link').exists()).toBe(false)
    expect(wrapper.find('.book-count-link').exists()).toBe(false)
    expect(wrapper.find('[data-testid="booking-bar"]').exists()).toBe(false)
    expect(notFound.get('.not-found-cta').attributes('href')).toBe('/')
  })

  it('shows the availability message when the service is down', async () => {
    await visitAsGuest()
    mockEndpoints({ [`GET ${EVENT_PATH}`]: { status: 503, body: {} } })

    const wrapper = mountDetail()
    await flushPromises()

    expect(wrapper.get('.load-error').text()).toBe(EVENT_UNAVAILABLE)
    expect(wrapper.find('.book-seats-link').exists()).toBe(false)
    expect(wrapper.find('[data-testid="event-not-found"]').exists()).toBe(false)
  })
})
