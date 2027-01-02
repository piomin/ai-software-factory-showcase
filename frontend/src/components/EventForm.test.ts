import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import EventForm from './EventForm.vue'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { ManagedEvent } from '../api/events'

const CREATE_PATH = '/api/events'
const MANAGEMENT_PATH = '/api/events/5/management'
/** Far enough ahead that no test run can ever catch up with it. */
const FUTURE = '2099-05-06T19:00'

const draft: ManagedEvent = {
  id: 5,
  name: 'Rock Fest',
  description: 'Three days of guitar noise.',
  venue: 'Main Stadium',
  city: 'Warsaw',
  startsAt: `${FUTURE}:00`,
  price: 199,
  capacity: 1000,
  availableTickets: 1000,
  soldTickets: 0,
  status: 'DRAFT',
  ownerId: 9,
  cancelReason: null,
  cancellationPending: false,
}

const publishedWithSales: ManagedEvent = {
  ...draft,
  id: 5,
  name: 'Jazz Evening',
  startsAt: FUTURE,
  price: 129.99,
  capacity: 200,
  availableTickets: 150,
  soldTickets: 50,
  status: 'PUBLISHED',
}

const publishedInPast: ManagedEvent = {
  ...publishedWithSales,
  startsAt: '2020-01-01T10:00:00',
  soldTickets: 0,
  availableTickets: 200,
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
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const key = `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`
    const reply = replies[key] ?? { status: 404, body: { title: 'Not Found', detail: `Unexpected call ${key}` } }
    return asResponse(reply.status, reply.body)
  })
}

type FetchCall = Parameters<typeof fetch>

function fetchCalls(): FetchCall[] {
  return vi.mocked(globalThis.fetch).mock.calls
}

function requestedCalls(): string[] {
  return fetchCalls().map((call) => `${(call[1]?.method ?? 'GET').toUpperCase()} ${String(call[0])}`)
}

function sentBody(): string {
  const calls = fetchCalls()
  return String(calls[calls.length - 1]?.[1]?.body)
}

function sentPayload(): Record<string, unknown> {
  return JSON.parse(sentBody()) as Record<string, unknown>
}

interface Fields {
  name?: string
  description?: string
  venue?: string
  city?: string
  startsAt?: string
  price?: string
  capacity?: string
}

/** Writes every field - valid values unless the test overrides one - and submits the form. */
async function fillAndSubmit(wrapper: VueWrapper, fields: Fields): Promise<void> {
  await wrapper.get('input[name="name"]').setValue(fields.name ?? 'Rock Fest')
  await wrapper.get('textarea[name="description"]').setValue(fields.description ?? 'Three days of guitar noise.')
  await wrapper.get('input[name="venue"]').setValue(fields.venue ?? 'Main Stadium')
  await wrapper.get('input[name="city"]').setValue(fields.city ?? 'Warsaw')
  await wrapper.get('input[name="startsAt"]').setValue(fields.startsAt ?? FUTURE)
  await wrapper.get('input[name="price"]').setValue(fields.price ?? '199')
  await wrapper.get('input[name="capacity"]').setValue(fields.capacity ?? '1000')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

function mountForm(event: ManagedEvent | null = null): VueWrapper {
  // The shared dialog listens on `document`, so the tree has to live inside it for keyboard tests.
  const host = document.createElement('div')
  document.body.appendChild(host)
  hosts.push(host)
  return mount(EventForm, { props: { event }, attachTo: host, global: { plugins: [router], stubs: { teleport: true } } })
}

const hosts: HTMLDivElement[] = []

afterEach(() => {
  for (const host of hosts.splice(0, hosts.length)) {
    host.remove()
  }
})

function problem(status: number, detail: string, errors?: Record<string, string>): Reply {
  return { status, body: { title: 'Bad Request', detail, status, ...(errors ? { errors } : {}) } }
}

describe('EventForm', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    await router.replace('/')
  })

  it('blocks an empty name with its own message and never calls the API', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, { name: '   ' })

    expect(wrapper.get('#event-name-error').text()).toBe('Name is required')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('blocks a name longer than 200 characters', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, { name: 'a'.repeat(201) })

    expect(wrapper.get('#event-name-error').text()).toBe('Name must be at most 200 characters')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('accepts a name of exactly 200 characters', async () => {
    mockEndpoints({ [`POST ${CREATE_PATH}`]: { status: 201, body: draft } })
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, { name: 'a'.repeat(200) })

    expect(wrapper.find('#event-name-error').exists()).toBe(false)
    expect(requestedCalls()).toEqual([`POST ${CREATE_PATH}`])
  })

  it('blocks a description longer than 4000 characters', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, { description: 'd'.repeat(4001) })

    expect(wrapper.get('#event-description-error').text()).toBe('Description must be at most 4000 characters')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('blocks a missing venue and a missing city with one message each', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, { venue: '', city: '' })

    expect(wrapper.get('#event-venue-error').text()).toBe('Venue is required')
    expect(wrapper.get('#event-city-error').text()).toBe('City is required')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('blocks an empty date', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, { startsAt: '' })

    expect(wrapper.get('#event-starts-at-error').text()).toBe('Date and time are required')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('blocks a start in the past when creating', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, { startsAt: '2020-01-01T10:00' })

    expect(wrapper.get('#event-starts-at-error').text()).toBe('The event must start in the future')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('blocks a negative price', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, { price: '-5' })

    expect(wrapper.get('#event-price-error').text()).toBe('Price must be 0 or more')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('blocks a non-integer capacity', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, { capacity: '10.5' })

    expect(wrapper.get('#event-capacity-error').text()).toBe('Capacity must be a whole number')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('blocks a capacity below one ticket', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, { capacity: '0' })

    expect(wrapper.get('#event-capacity-error').text()).toBe('Capacity must be at least 1')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('shows nothing before the first submit attempt', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    await wrapper.get('input[name="name"]').setValue('')

    expect(wrapper.find('#event-name-error').exists()).toBe(false)
    expect(fetchCalls()).toHaveLength(0)
  })

  it('creates an event with one call and the typed payload', async () => {
    mockEndpoints({ [`POST ${CREATE_PATH}`]: { status: 201, body: draft } })
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, {})

    expect(requestedCalls()).toEqual([`POST ${CREATE_PATH}`])
    expect(sentBody()).toBe(
      JSON.stringify({
        name: 'Rock Fest',
        description: 'Three days of guitar noise.',
        venue: 'Main Stadium',
        city: 'Warsaw',
        startsAt: FUTURE,
        price: 199,
        capacity: 1000,
      }),
    )
    expect(wrapper.emitted('saved')).toEqual([[draft]])
  })

  it('edits an event through the management endpoint with its prefilled values', async () => {
    mockEndpoints({ [`PUT ${MANAGEMENT_PATH}`]: { status: 200, body: draft } })
    const wrapper = mountForm(draft)

    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(requestedCalls()).toEqual([`PUT ${MANAGEMENT_PATH}`])
    expect(sentBody()).toBe(
      JSON.stringify({
        name: 'Rock Fest',
        description: 'Three days of guitar noise.',
        venue: 'Main Stadium',
        city: 'Warsaw',
        startsAt: FUTURE,
        price: 199,
        capacity: 1000,
      }),
    )
    expect(wrapper.emitted('saved')).toEqual([[draft]])
  })

  it('lets an edit drop the start into the past and lets the server decide', async () => {
    mockEndpoints({ [`PUT ${MANAGEMENT_PATH}`]: { status: 200, body: publishedInPast } })
    const wrapper = mountForm(publishedInPast)

    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.find('#event-starts-at-error').exists()).toBe(false)
    expect(requestedCalls()).toEqual([`PUT ${MANAGEMENT_PATH}`])
    expect(sentPayload()).toMatchObject({ startsAt: '2020-01-01T10:00' })
  })

  it('keeps the price read-only with a hint once a published event sold tickets', async () => {
    mockEndpoints({})
    const wrapper = mountForm(publishedWithSales)

    const price = wrapper.get<HTMLInputElement>('input[name="price"]')
    expect(price.attributes('readonly')).toBeDefined()
    expect(price.element.value).toBe('129.99')
    expect(wrapper.get('#event-price-hint').text()).toContain('The price is frozen while tickets are sold')
    expect(wrapper.get('input[name="capacity"]').attributes('readonly')).toBeUndefined()
  })

  it('keeps the price editable for a draft and a published event without sales', async () => {
    mockEndpoints({})

    const draftForm = mountForm(draft)
    expect(draftForm.get('input[name="price"]').attributes('readonly')).toBeUndefined()
    expect(draftForm.find('#event-price-hint').exists()).toBe(false)
    draftForm.unmount()

    const unpublished = mountForm(publishedInPast)
    expect(unpublished.get('input[name="price"]').attributes('readonly')).toBeUndefined()
  })

  it('still sends the unchanged price of an event whose price is frozen', async () => {
    mockEndpoints({ [`PUT ${MANAGEMENT_PATH}`]: { status: 200, body: publishedWithSales } })
    const wrapper = mountForm(publishedWithSales)

    await wrapper.get('input[name="name"]').setValue('Jazz Evening Late')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(sentPayload()).toMatchObject({ name: 'Jazz Evening Late', price: 129.99 })
  })

  it('shows a rejected start date from the server next to the date field', async () => {
    mockEndpoints({
      [`PUT ${MANAGEMENT_PATH}`]: problem(400, "Validation failed for field 'startsAt'", {
        startsAt: 'An event that starts in the past cannot be published',
      }),
    })
    const wrapper = mountForm(publishedInPast)

    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('#event-starts-at-error').text()).toBe('An event that starts in the past cannot be published')
    expect(wrapper.find('.form-error').exists()).toBe(false)
    expect(wrapper.emitted('saved')).toBeUndefined()
  })

  it('shows the server message for a capacity below the sold tickets under capacity', async () => {
    mockEndpoints({
      [`PUT ${MANAGEMENT_PATH}`]: problem(400, "Validation failed for field 'capacity'", {
        capacity: 'capacity 10 is below the 50 tickets already sold',
      }),
    })
    const wrapper = mountForm(publishedWithSales)

    await wrapper.get('input[name="capacity"]').setValue('10')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('#event-capacity-error').text()).toBe('capacity 10 is below the 50 tickets already sold')
    expect(wrapper.emitted('saved')).toBeUndefined()
  })

  it('shows a frozen-price conflict as an error banner', async () => {
    mockEndpoints({
      [`PUT ${MANAGEMENT_PATH}`]: {
        status: 409,
        body: {
          title: 'Event Price Frozen',
          detail: 'The price is frozen once tickets are reserved; event 5 already sold 50 tickets',
          status: 409,
        },
      },
    })
    const wrapper = mountForm(publishedWithSales)

    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.form-error').text()).toBe(
      'The price is frozen once tickets are reserved; event 5 already sold 50 tickets',
    )
    expect(wrapper.emitted('saved')).toBeUndefined()
  })

  it('shows the availability fallback when the service cannot be reached', async () => {
    mockEndpoints({ [`POST ${CREATE_PATH}`]: { status: 503 } })
    const wrapper = mountForm()

    await fillAndSubmit(wrapper, {})

    expect(wrapper.get('.form-error').text()).toBe('Events are temporarily unavailable')
  })

  it('groups the fields into About, Place and time and Tickets sections', () => {
    mockEndpoints({})
    const wrapper = mountForm()

    const legends = wrapper.findAll('.fieldset legend').map((legend) => legend.text())
    expect(legends).toEqual(['About', 'Place and time', 'Tickets'])
    expect(wrapper.findAll('.fieldset')).toHaveLength(3)
  })

  it('previews the poster and the card summary live while the organizer types', async () => {
    mockEndpoints({})
    const wrapper = mountForm()

    expect(wrapper.get('.preview-name').text()).toBe('Your event name')
    expect(wrapper.find('.event-poster').exists()).toBe(true)
    const before = wrapper.get('.event-poster').attributes('data-variant')

    await wrapper.get('input[name="name"]').setValue('Sunset Jazz Night')
    await wrapper.get('input[name="startsAt"]').setValue(FUTURE)
    await wrapper.get('input[name="venue"]').setValue('Blue Note Club')
    await wrapper.get('input[name="city"]').setValue('Warsaw')
    await wrapper.get('input[name="price"]').setValue('129.99')

    expect(wrapper.get('.preview-name').text()).toBe('Sunset Jazz Night')
    expect(wrapper.get('.preview-date').text()).toBe('Wed, 6 May 2099 · 19:00')
    expect(wrapper.get('.preview-place').text()).toBe('Blue Note Club · Warsaw')
    expect(wrapper.get('.preview-price').text()).toContain('129,99')
    // The poster re-draws from the typed name instead of staying a static image.
    expect(wrapper.get('.event-poster').attributes('data-variant')).not.toBe(before)
  })

  it('closes the form without saving when the organizer cancels', async () => {
    mockEndpoints({})
    const wrapper = mountForm(draft)

    await wrapper.get('button.close').trigger('click')

    expect(wrapper.emitted('closed')).toHaveLength(1)
    expect(fetchCalls()).toHaveLength(0)
  })

  it('closes the form without saving on Escape, like the shared dialog promises', async () => {
    mockEndpoints({})
    const wrapper = mountForm(draft)

    await wrapper.get('[role="dialog"]').trigger('keydown', { key: 'Escape' })

    expect(wrapper.emitted('closed')).toHaveLength(1)
    expect(fetchCalls()).toHaveLength(0)
  })
})
