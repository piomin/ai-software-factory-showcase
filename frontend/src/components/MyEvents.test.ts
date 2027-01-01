import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import MyEvents from './MyEvents.vue'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { OwnedEvent } from '../api/events'

const TOKEN_KEY = 'auth.token'
const ROLE_KEY = 'auth.role'
const MY_EVENTS_PATH = '/api/events/mine'
const MANAGEMENT_PATH = '/api/events/5/management'
const PUBLISH_PATH = '/api/events/5/publish'

const draft: OwnedEvent = {
  id: 5,
  name: 'Rock Fest',
  status: 'DRAFT',
  startsAt: '2025-09-01T18:00',
  venue: 'Main Stadium',
  city: 'Warsaw',
  price: 199,
  capacity: 1000,
  availableTickets: 1000,
  soldTickets: 0,
  cancelReason: null,
  cancellationPending: false,
}

const published: OwnedEvent = {
  id: 4,
  name: 'Jazz Evening',
  status: 'PUBLISHED',
  startsAt: '2025-08-02T19:00',
  venue: 'Blue Note Club',
  city: 'Warsaw',
  price: 129.99,
  capacity: 200,
  availableTickets: 150,
  soldTickets: 50,
  cancelReason: null,
  cancellationPending: false,
}

const cancelled: OwnedEvent = {
  id: 3,
  name: 'Blues Night',
  status: 'CANCELLED',
  startsAt: '2025-07-03T20:00',
  venue: 'Small Room',
  city: 'Krakow',
  price: 89,
  capacity: 120,
  availableTickets: 0,
  soldTickets: 30,
  cancelReason: 'The venue flooded',
  cancellationPending: false,
}

const finished: OwnedEvent = {
  id: 2,
  name: 'Folk Evening',
  status: 'FINISHED',
  startsAt: '2025-06-04T17:00',
  venue: 'Barn',
  city: 'Gdansk',
  price: 40,
  capacity: 60,
  availableTickets: 0,
  soldTickets: 60,
  cancelReason: null,
  cancellationPending: false,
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
 * Stubs `fetch` per `<METHOD> <path>`; a list of replies is consumed call by call (the last one
 * repeats) so a reload can answer differently than the first load. Anything unexpected answers 404.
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

function signInAsOrganizer(): void {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-organizer')
  sessionStorage.setItem(ROLE_KEY, 'ORGANIZER')
  resetAuth()
}

function mountEvents(props: Record<string, unknown> = {}): VueWrapper {
  return mount(MyEvents, { props, global: { plugins: [router] } })
}

describe('MyEvents', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    await router.replace('/')
  })

  it('renders badged statuses, posters and formatted dates in the order the API returned them', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft, published, cancelled, finished] },
    })

    const wrapper = mountEvents()
    await flushPromises()

    const rows = wrapper.findAll('.data-table-row')
    expect(rows).toHaveLength(4)
    expect(rows.map((row) => row.find('.status').text())).toEqual([
      'Draft',
      'Published',
      'Cancelled',
      'Finished',
    ])
    expect(rows.map((row) => row.find('.sold').text())).toEqual(['0', '50', '30', '60'])
    expect(rows.map((row) => row.find('.available').text())).toEqual(['1000', '150', '0', '0'])
    expect(rows[1]?.find('.event-name').text()).toBe('Jazz Evening')
    expect(rows[1]?.find('.date').text()).toBe('Sat, 2 August 2025 · 19:00')
    expect(rows[1]?.find('.date').text()).not.toContain(published.startsAt)
    // Every row carries the kit poster thumbnail and a StatusBadge pill, not the raw enum.
    expect(rows.map((row) => row.findAll('.event-poster').length)).toEqual([1, 1, 1, 1])
    expect(rows.every((row) => row.get('.status').classes().includes('status-badge'))).toBe(true)
    expect(rows[1]?.get('.event-poster').attributes('data-size')).toBe('thumbnail')
  })

  it('draws the sold share as a capacity bar that never divides by zero', async () => {
    signInAsOrganizer()
    const withoutCapacity: OwnedEvent = { ...published, id: 8, capacity: 0, availableTickets: 0, soldTickets: 0 }
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [published, withoutCapacity] } })

    const wrapper = mountEvents()
    await flushPromises()

    const [filled, empty] = wrapper.findAll('.data-table-row')
    expect(filled?.get('.capacity-bar-fill').attributes('style')).toContain('width: 25%')
    expect(filled?.get('.capacity-bar').attributes('aria-label')).toBe('50 of 200 tickets sold')
    expect(empty?.get('.capacity-bar-fill').attributes('style')).toContain('width: 0%')
    expect(empty?.get('.capacity-bar-fill').attributes('style')).not.toContain('NaN')
  })

  it('shows the cancellation reason of a cancelled event and offers no action on it', async () => {
    signInAsOrganizer()
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [cancelled] } })

    const wrapper = mountEvents()
    await flushPromises()

    expect(wrapper.get('.cancel-reason').text()).toBe('The venue flooded')
    expect(wrapper.get('.data-table-row').findAll('button')).toHaveLength(0)
  })

  it('offers no action on a finished event', async () => {
    signInAsOrganizer()
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [finished] } })

    const wrapper = mountEvents()
    await flushPromises()

    expect(wrapper.get('.no-actions').text()).toBe('No actions')
    expect(wrapper.get('.data-table-row').findAll('button')).toHaveLength(0)
  })

  it('offers edit, publish and delete on a draft and edit and cancel on a published event', async () => {
    signInAsOrganizer()
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft, published] } })

    const wrapper = mountEvents()
    await flushPromises()

    const [draftRow, publishedRow] = wrapper.findAll('.data-table-row')
    expect(draftRow?.findAll('button').map((button) => button.text())).toEqual([
      'Edit',
      'Publish',
      'Delete',
    ])
    expect(publishedRow?.findAll('button').map((button) => button.text())).toEqual(['Edit', 'Cancel'])
    // No form or dialog is mounted yet, so those buttons stay inert.
    expect(draftRow?.get('button.edit').attributes('disabled')).toBeDefined()
    expect(publishedRow?.get('button.cancel').attributes('disabled')).toBeDefined()
    expect(draftRow?.get('button.publish').attributes('disabled')).toBeUndefined()
  })

  it('links a published event to its check-in screen and every other state to none', async () => {
    signInAsOrganizer()
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft, published, cancelled, finished] } })

    const wrapper = mountEvents()
    await flushPromises()

    const rows = wrapper.findAll('.data-table-row')
    expect(rows[1]?.get('.check-in').attributes('href')).toBe('/my-events/4/check-in')
    expect(rows[1]?.get('.check-in').text()).toBe('Check-in')
    expect(rows[0]?.find('.check-in').exists()).toBe(false)
    expect(rows[2]?.find('.check-in').exists()).toBe(false)
    expect(rows[3]?.find('.check-in').exists()).toBe(false)
  })

  it('enables edit and cancel and emits them with the event once a parent listens', async () => {
    signInAsOrganizer()
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft, published] } })

    const wrapper = mountEvents({ onEdit: vi.fn(), onCancel: vi.fn() })
    await flushPromises()

    const [draftRow, publishedRow] = wrapper.findAll('.data-table-row')
    expect(draftRow?.get('button.edit').attributes('disabled')).toBeUndefined()
    expect(publishedRow?.get('button.cancel').attributes('disabled')).toBeUndefined()

    await draftRow?.get('button.edit').trigger('click')
    await publishedRow?.get('button.cancel').trigger('click')

    expect(wrapper.emitted('edit')).toEqual([[draft]])
    expect(wrapper.emitted('cancel')).toEqual([[published]])
  })

  it('publishes a draft through the API client and reloads the list', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: [
        { status: 200, body: [draft] },
        { status: 200, body: [{ ...published, id: 5 }] },
      ],
      [`POST ${PUBLISH_PATH}`]: { status: 200, body: { ...published, id: 5 } },
    })

    const wrapper = mountEvents()
    await flushPromises()

    await wrapper.get('button.publish').trigger('click')
    await flushPromises()

    expect(requestedCalls()).toEqual([
      `GET ${MY_EVENTS_PATH}`,
      `POST ${PUBLISH_PATH}`,
      `GET ${MY_EVENTS_PATH}`,
    ])
    expect(wrapper.get('.status').text()).toBe('Published')
    expect(wrapper.find('button.publish').exists()).toBe(false)
    expect(wrapper.find('.action-error').exists()).toBe(false)
  })

  it('shows the server message and keeps the list when publishing is refused', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft] },
      [`POST ${PUBLISH_PATH}`]: {
        status: 400,
        body: { title: 'Bad Request', detail: 'An event that starts in the past cannot be published', status: 400 },
      },
    })

    const wrapper = mountEvents()
    await flushPromises()

    await wrapper.get('button.publish').trigger('click')
    await flushPromises()

    expect(wrapper.get('.action-error').text()).toBe('An event that starts in the past cannot be published')
    expect(requestedCalls()).toEqual([`GET ${MY_EVENTS_PATH}`, `POST ${PUBLISH_PATH}`])
    expect(wrapper.findAll('.data-table-row')).toHaveLength(1)
  })

  it('deletes a draft through the API client and reloads the list', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: [
        { status: 200, body: [draft] },
        { status: 200, body: [] },
      ],
      [`DELETE ${MANAGEMENT_PATH}`]: { status: 204 },
    })

    const wrapper = mountEvents()
    await flushPromises()

    await wrapper.get('button.delete').trigger('click')
    await flushPromises()

    expect(requestedCalls()).toEqual([
      `GET ${MY_EVENTS_PATH}`,
      `DELETE ${MANAGEMENT_PATH}`,
      `GET ${MY_EVENTS_PATH}`,
    ])
    expect(wrapper.get('.empty').text()).toBe('You have no events yet.')
  })

  it('shows the server message when deleting is refused', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: {
        status: 200,
        body: [{ ...draft, soldTickets: 4, availableTickets: 996 }],
      },
      [`DELETE ${MANAGEMENT_PATH}`]: {
        status: 409,
        body: { title: 'Conflict', detail: 'Tickets were already sold - cancel the event instead', status: 409 },
      },
    })

    const wrapper = mountEvents()
    await flushPromises()

    await wrapper.get('button.delete').trigger('click')
    await flushPromises()

    expect(wrapper.get('.action-error').text()).toBe('Tickets were already sold - cancel the event instead')
    expect(wrapper.findAll('.data-table-row')).toHaveLength(1)
  })

  it('reports an accepted publish inside the row of that one event', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: [
        { status: 200, body: [draft, finished] },
        { status: 200, body: [{ ...published, id: 5 }, finished] },
      ],
      [`POST ${PUBLISH_PATH}`]: { status: 200, body: { ...published, id: 5 } },
    })

    const wrapper = mountEvents()
    await flushPromises()

    await wrapper.get('button.publish').trigger('click')
    await flushPromises()

    const rows = wrapper.findAll('.data-table-row')
    expect(rows).toHaveLength(2)
    expect(rows[0]?.get('.action-message').text()).toBe('Event published')
    expect(rows[1]?.find('.action-message').exists()).toBe(false)
    expect(wrapper.find('.action-error').exists()).toBe(false)
  })

  it('names the waiting publish on its button while the answer is outstanding', async () => {
    signInAsOrganizer()
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft] } })

    let settlePublish!: (response: Response) => void
    const outstanding = new Promise<Response>((resolve) => {
      settlePublish = resolve
    })
    vi.mocked(globalThis.fetch).mockImplementation(async (input, init) => {
      const method = (init?.method ?? 'GET').toUpperCase()
      if (method === 'POST') {
        return outstanding
      }
      return asResponse(200, [draft])
    })

    const wrapper = mountEvents()
    await flushPromises()

    await wrapper.get('button.publish').trigger('click')
    await flushPromises()

    const publish = wrapper.get('button.publish')
    expect(publish.text()).toBe('Publishing...')
    expect(publish.attributes('aria-busy')).toBe('true')
    expect(publish.attributes('disabled')).toBeDefined()
    expect(wrapper.find('.action-message').exists()).toBe(false)

    settlePublish(asResponse(200, { ...published, id: 5 }))
    await flushPromises()
    await flushPromises()

    expect(wrapper.get('button.publish').text()).toBe('Publish')
  })

  it('names the waiting delete on its button while the answer is outstanding', async () => {
    signInAsOrganizer()
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft] } })

    let settleDelete!: (response: Response) => void
    const outstanding = new Promise<Response>((resolve) => {
      settleDelete = resolve
    })
    let listCalls = 0
    vi.mocked(globalThis.fetch).mockImplementation(async (input, init) => {
      const method = (init?.method ?? 'GET').toUpperCase()
      if (method === 'DELETE') {
        return outstanding
      }
      listCalls += 1
      return asResponse(200, listCalls === 1 ? [draft] : [])
    })

    const wrapper = mountEvents()
    await flushPromises()

    await wrapper.get('button.delete').trigger('click')
    await flushPromises()

    const deleteButton = wrapper.get('button.delete')
    expect(deleteButton.text()).toBe('Deleting...')
    expect(deleteButton.attributes('aria-busy')).toBe('true')

    settleDelete(asResponse(204))
    await flushPromises()
    await flushPromises()

    expect(wrapper.get('.empty').text()).toBe('You have no events yet.')
    expect(wrapper.get('.action-message').text()).toBe('Event deleted')
  })

  it('renders a notice handed in by the parent inside the row of its event', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft, published] },
    })

    const wrapper = mountEvents({
      notice: { eventId: published.id, text: 'Event cancelled', tone: 'success' },
    })
    await flushPromises()

    const rows = wrapper.findAll('.data-table-row')
    expect(rows[1]?.get('.action-message').text()).toBe('Event cancelled')
    expect(rows[0]?.find('.action-message').exists()).toBe(false)
  })

  it('reports a notice about an event the list no longer holds above the table', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft] },
    })

    const wrapper = mountEvents({
      notice: { eventId: published.id, text: 'Event cancelled', tone: 'success' },
    })
    await flushPromises()

    expect(wrapper.find('.action-message').text()).toBe('Event cancelled')
    expect(wrapper.findAll('.data-table-row')).toHaveLength(1)
  })

  it('shows the availability fallback with a retry that reloads the list', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: [
        { status: 503, body: { title: 'Service Unavailable', detail: 'no body' } },
        { status: 200, body: [draft] },
      ],
    })

    const wrapper = mountEvents()
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe('Events are temporarily unavailable')
    expect(wrapper.find('.data-table-row').exists()).toBe(false)
    expect(wrapper.find('.empty').exists()).toBe(false)

    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(wrapper.find('.load-error').exists()).toBe(false)
    expect(wrapper.findAll('.data-table-row')).toHaveLength(1)
    expect(requestedCalls().filter((call) => call === `GET ${MY_EVENTS_PATH}`)).toHaveLength(2)
  })

  it('still offers Try again when the retry runs into the same failure', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: { status: 503, body: { title: 'Service Unavailable', detail: 'no body' } },
    })

    const wrapper = mountEvents()
    await flushPromises()

    await wrapper.get('.retry-button').trigger('click')
    await flushPromises()

    expect(wrapper.get('.load-error-message').text()).toBe('Events are temporarily unavailable')
    expect(wrapper.get('.retry-button').text()).toBe('Try again')
    expect(requestedCalls().filter((call) => call === `GET ${MY_EVENTS_PATH}`)).toHaveLength(2)
  })

  it('renders the no-access message instead of the list when the API answers 403', async () => {
    signInAsOrganizer()
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: {
        status: 403,
        body: { title: 'Forbidden', detail: 'Only organizers may list their events', status: 403 },
      },
    })

    const wrapper = mountEvents()
    await flushPromises()

    expect(wrapper.get('.no-access-message').text()).toBe('You do not have access to the organizer area.')
    expect(wrapper.find('table').exists()).toBe(false)
    expect(wrapper.find('.load-error').exists()).toBe(false)
  })

  it('renders the no-access message for a signed-in customer without calling the API', async () => {
    sessionStorage.clear()
    sessionStorage.setItem(TOKEN_KEY, 'jwt-customer')
    sessionStorage.setItem(ROLE_KEY, 'CUSTOMER')
    resetAuth()
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(asResponse(200, []))

    const wrapper = mountEvents()
    await flushPromises()

    expect(wrapper.get('.no-access-message').text()).toBe('You do not have access to the organizer area.')
    expect(wrapper.find('table').exists()).toBe(false)
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('shows the empty state when the organizer owns no events', async () => {
    signInAsOrganizer()
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [] } })

    const wrapper = mountEvents()
    await flushPromises()

    expect(wrapper.get('.empty').text()).toBe('You have no events yet.')
    expect(wrapper.find('table').exists()).toBe(false)
  })
})
