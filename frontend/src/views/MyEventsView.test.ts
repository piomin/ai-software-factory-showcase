import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import MyEventsView from './MyEventsView.vue'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { ManagedEvent, OwnedEvent } from '../api/events'

const TOKEN_KEY = 'auth.token'
const ROLE_KEY = 'auth.role'
const MY_EVENTS_PATH = '/api/events/mine'
const MANAGEMENT_PATH = '/api/events/5/management'
const CREATE_PATH = '/api/events'
const CANCEL_PATH = '/api/events/4/cancel'

const draft: OwnedEvent = {
  id: 5,
  name: 'Rock Fest',
  status: 'DRAFT',
  startsAt: '2099-05-06T19:00',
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
  startsAt: '2099-08-02T19:00',
  venue: 'Blue Note Club',
  city: 'Warsaw',
  price: 129.99,
  capacity: 200,
  availableTickets: 150,
  soldTickets: 50,
  cancelReason: null,
  cancellationPending: false,
}

const draftDetails: ManagedEvent = {
  ...draft,
  description: 'Three days of guitar noise.',
  ownerId: 9,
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

const hosts: HTMLDivElement[] = []

function mountView(): VueWrapper {
  // The form and the cancel dialog are teleported dialogs whose keyboard handling lives on `document`.
  const host = document.createElement('div')
  document.body.appendChild(host)
  hosts.push(host)
  return mount(MyEventsView, { attachTo: host, global: { plugins: [router], stubs: { teleport: true } } })
}

afterEach(() => {
  for (const host of hosts.splice(0, hosts.length)) {
    host.remove()
  }
})

describe('MyEventsView', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    signInAsOrganizer()
    await router.replace('/')
  })

  it('shows the organizer list with a button that opens an empty create form', async () => {
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft] } })

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.findAll('.data-table-row')).toHaveLength(1)
    expect(wrapper.find('.event-form').exists()).toBe(false)

    await wrapper.get('button.new-event').trigger('click')

    expect(wrapper.get('.dialog-title').text()).toBe('New event')
    expect(wrapper.get<HTMLInputElement>('input[name="name"]').element.value).toBe('')
    expect(wrapper.find('button.save').attributes('disabled')).toBeUndefined()
  })

  it('creates an event from the form and reloads the list', async () => {
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: [
        { status: 200, body: [] },
        { status: 200, body: [draft] },
      ],
      [`POST ${CREATE_PATH}`]: { status: 201, body: draftDetails },
    })

    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.get('.empty').text()).toBe('You have no events yet.')

    await wrapper.get('button.new-event').trigger('click')
    await wrapper.get('input[name="name"]').setValue('Rock Fest')
    await wrapper.get('textarea[name="description"]').setValue('Three days of guitar noise.')
    await wrapper.get('input[name="venue"]').setValue('Main Stadium')
    await wrapper.get('input[name="city"]').setValue('Warsaw')
    await wrapper.get('input[name="startsAt"]').setValue('2099-05-06T19:00')
    await wrapper.get('input[name="price"]').setValue('199')
    await wrapper.get('input[name="capacity"]').setValue('1000')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(requestedCalls()).toEqual([`GET ${MY_EVENTS_PATH}`, `POST ${CREATE_PATH}`, `GET ${MY_EVENTS_PATH}`])
    expect(wrapper.find('.event-form').exists()).toBe(false)
    expect(wrapper.findAll('.data-table-row')).toHaveLength(1)
  })

  it('loads the full event before editing and sends the change to the management endpoint', async () => {
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: [
        { status: 200, body: [draft] },
        { status: 200, body: [{ ...draft, name: 'Rock Fest II' }] },
      ],
      [`GET ${MANAGEMENT_PATH}`]: { status: 200, body: draftDetails },
      [`PUT ${MANAGEMENT_PATH}`]: { status: 200, body: { ...draftDetails, name: 'Rock Fest II' } },
    })

    const wrapper = mountView()
    await flushPromises()

    await wrapper.get('.data-table-row button.edit').trigger('click')
    await flushPromises()

    expect(requestedCalls()).toEqual([`GET ${MY_EVENTS_PATH}`, `GET ${MANAGEMENT_PATH}`])
    expect(wrapper.get('.dialog-title').text()).toBe('Edit event')
    expect(wrapper.get<HTMLInputElement>('textarea[name="description"]').element.value).toBe(
      'Three days of guitar noise.',
    )

    await wrapper.get('input[name="name"]').setValue('Rock Fest II')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(requestedCalls()).toEqual([
      `GET ${MY_EVENTS_PATH}`,
      `GET ${MANAGEMENT_PATH}`,
      `PUT ${MANAGEMENT_PATH}`,
      `GET ${MY_EVENTS_PATH}`,
    ])
    expect(wrapper.get('.data-table-row .event-name').text()).toBe('Rock Fest II')
  })

  it('keeps the list visible while the details of an event cannot be loaded', async () => {
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [draft] },
      [`GET ${MANAGEMENT_PATH}`]: {
        status: 404,
        body: { title: 'Event Not Found', detail: 'Event 5 does not belong to you', status: 404 },
      },
    })

    const wrapper = mountView()
    await flushPromises()

    await wrapper.get('.data-table-row button.edit').trigger('click')
    await flushPromises()

    expect(wrapper.get('.edit-load-error').text()).toBe('Event 5 does not belong to you')
    expect(wrapper.find('.event-form').exists()).toBe(false)
    expect(wrapper.findAll('.data-table-row')).toHaveLength(1)
  })

  it('opens the cancel dialog from a published row and refreshes the list once cancelled', async () => {
    mockEndpoints({
      [`GET ${MY_EVENTS_PATH}`]: [
        { status: 200, body: [published] },
        { status: 200, body: [{ ...published, status: 'CANCELLED', cancelReason: 'The venue flooded' }] },
      ],
      [`POST ${CANCEL_PATH}`]: {
        status: 200,
        body: { status: 'CANCELLED', cancelReason: 'The venue flooded', refundsPending: false },
      },
    })

    const wrapper = mountView()
    await flushPromises()

    await wrapper.get('.data-table-row button.cancel').trigger('click')
    await flushPromises()

    expect(wrapper.get('.cancel-dialog .reservation-summary').text()).toContain('will be cancelled')
    expect(wrapper.find('.data-table-row').exists()).toBe(true)

    await wrapper.get('textarea[name="reason"]').setValue('The venue flooded')
    await wrapper.get('button.confirm').trigger('click')
    await flushPromises()

    expect(requestedCalls()).toEqual([`GET ${MY_EVENTS_PATH}`, `POST ${CANCEL_PATH}`, `GET ${MY_EVENTS_PATH}`])
    expect(wrapper.find('.event-form').exists()).toBe(false)
    expect(wrapper.get('.data-table-row .status').text()).toBe('Cancelled')
    expect(wrapper.get('.data-table-row .action-message').text()).toBe('Event cancelled')
  })

  it('closes the dialog without cancelling when the organizer keeps the event', async () => {
    mockEndpoints({ [`GET ${MY_EVENTS_PATH}`]: { status: 200, body: [published] } })

    const wrapper = mountView()
    await flushPromises()

    await wrapper.get('.data-table-row button.cancel').trigger('click')
    await flushPromises()
    await wrapper.get('button.dismiss').trigger('click')

    expect(wrapper.find('.cancel-dialog').exists()).toBe(false)
    expect(requestedCalls()).toEqual([`GET ${MY_EVENTS_PATH}`])
  })
})
