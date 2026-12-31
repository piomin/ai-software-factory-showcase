import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

import EventListView from './EventListView.vue'
import { router } from '../router'
import type { Event } from '../api/events'

const EVENTS_PATH = '/api/events'

/** Intl puts a non-breaking space before "zł"; VTU does not normalize it. */
const normalize = (text: string) => text.replace(/\u00A0/g, ' ')

const upcoming: Event = {
  id: 1,
  name: 'Rock Fest',
  venue: 'Main Stadium',
  city: 'Warsaw',
  description: 'Three days of rock.',
  date: '2099-06-15',
  status: 'PUBLISHED',
  availableTickets: 5000,
  price: 199,
}

const past: Event = {
  ...upcoming,
  id: 2,
  name: 'Jazz Evening',
  venue: 'Blue Note Club',
  city: 'Gdansk',
  date: '2025-07-20',
  price: 129.99,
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

/** Stubs `fetch` for `GET /api/events`; a queue answers call by call, later calls repeat the last reply. */
function mockEventsEndpoint(replies: { status: number; body?: unknown }[]): void {
  let call = 0
  vi.spyOn(globalThis, 'fetch').mockImplementation(async () => {
    const reply = replies[Math.min(call, replies.length - 1)]
    call += 1
    return asResponse(reply.status, reply.body)
  })
}

function requestedPaths(): string[] {
  return vi.mocked(globalThis.fetch).mock.calls.map((call) => String(call[0]))
}

describe('EventListView', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    await router.replace('/')
  })

  it('shows the loading skeleton before the catalogue arrives', async () => {
    mockEventsEndpoint([{ status: 200, body: [upcoming] }])

    const wrapper = mount(EventListView, { global: { plugins: [router] } })

    expect(wrapper.find('[role="status"]').exists()).toBe(true)

    await flushPromises()

    expect(wrapper.find('[role="status"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="event-hero"]').text()).toContain('Rock Fest')
  })

  it('renders the hero and the poster grid from the events endpoint', async () => {
    mockEventsEndpoint([{ status: 200, body: [past, upcoming] }])

    const wrapper = mount(EventListView, { global: { plugins: [router] } })
    await flushPromises()

    const hero = wrapper.get('[data-testid="event-hero"]')
    expect(hero.text()).toContain('Rock Fest')
    expect(hero.text()).toContain('Warsaw')
    expect(hero.get('[data-testid="event-poster"]').attributes('data-size')).toBe('hero')
    expect(hero.get('.book-link').attributes('href')).toBe('/book/1')

    const cards = wrapper.findAll('.event-card')
    expect(cards).toHaveLength(1)
    expect(cards[0]?.text()).toContain('Jazz Evening')
    expect(cards[0]?.text()).toContain('Blue Note Club')
    expect(cards[0]?.text()).toContain('Gdansk')
    expect(normalize(cards[0]?.text() ?? '')).toContain('129,99 zł')
    expect(cards[0]?.get('.event-link').attributes('href')).toBe('/events/2')
  })

  it('renders the empty state when the catalogue has no events', async () => {
    mockEventsEndpoint([{ status: 200, body: [] }])

    const wrapper = mount(EventListView, { global: { plugins: [router] } })
    await flushPromises()

    expect(wrapper.text()).toContain('No events available')
    expect(wrapper.find('.event-grid').exists()).toBe(false)
  })

  it('shows the designed error alert and reloads the catalogue when retry is clicked', async () => {
    mockEventsEndpoint([
      { status: 503 },
      { status: 200, body: [upcoming] },
    ])

    const wrapper = mount(EventListView, { global: { plugins: [router] } })
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toContain('The service is temporarily unavailable')

    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(requestedPaths()).toEqual([EVENTS_PATH, EVENTS_PATH])
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="event-hero"]').text()).toContain('Rock Fest')
  })
})
