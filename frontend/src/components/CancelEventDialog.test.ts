import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import CancelEventDialog from './CancelEventDialog.vue'
import { formatPln } from '../utils/formatPrice'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { EventCancellation } from '../api/events'

/** Same shape the dialog declares for its `event` prop, satisfied by `OwnedEvent` and `ManagedEvent`. */
interface CancellableEvent {
  id: number
  name: string
  price: number
  capacity: number
  availableTickets: number
  soldTickets: number
}

const CANCEL_PATH = '/api/events/4/cancel'
const REASON = 'The venue flooded'

/** 50 sold + 30 still held by a cart of the 200 seats, each at 129.99 PLN. */
const event: CancellableEvent = {
  id: 4,
  name: 'Jazz Evening',
  price: 129.99,
  capacity: 200,
  availableTickets: 120,
  soldTickets: 50,
}

const settled: EventCancellation = { status: 'CANCELLED', cancelReason: REASON, refundsPending: false }
const pending: EventCancellation = { status: 'CANCELLED', cancelReason: REASON, refundsPending: true }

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

function cancelBodies(): string[] {
  return fetchCalls().map((call) => String((call[1] as RequestInit).body))
}

const hosts: HTMLDivElement[] = []

function mountDialog(target: CancellableEvent = event): VueWrapper {
  // The shared dialog listens on `document`, so the tree has to live inside it for keyboard tests.
  const host = document.createElement('div')
  document.body.appendChild(host)
  hosts.push(host)
  return mount(CancelEventDialog, { props: { event: target }, attachTo: host, global: { plugins: [router], stubs: { teleport: true } } })
}

afterEach(() => {
  for (const host of hosts.splice(0, hosts.length)) {
    host.remove()
  }
})

async function typeReason(wrapper: VueWrapper, reason: string): Promise<void> {
  await wrapper.get('textarea[name="reason"]').setValue(reason)
}

async function confirm(wrapper: VueWrapper): Promise<void> {
  await wrapper.get('button.confirm').trigger('click')
  await flushPromises()
}

describe('CancelEventDialog', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    await router.replace('/')
  })

  it('summarises the reservations and the refund total before confirming', async () => {
    mockEndpoints({})

    const wrapper = mountDialog()

    expect(wrapper.get('.reservation-summary').text()).toBe(
      `80 reservations will be cancelled, total refund ${formatPln(50 * 129.99)}`,
    )
    expect(fetchCalls()).toHaveLength(0)
  })

  it('counts only the sold tickets when nothing is held', async () => {
    mockEndpoints({})

    const wrapper = mountDialog({ ...event, availableTickets: 150 })

    expect(wrapper.get('.reservation-summary').text()).toBe(
      `50 reservations will be cancelled, total refund ${formatPln(6499.5)}`,
    )
  })

  it('blocks an empty reason and never calls the service', async () => {
    mockEndpoints({})
    const wrapper = mountDialog()

    await confirm(wrapper)

    expect(wrapper.get('#cancel-reason-error').text()).toBe('reason is required')
    expect(fetchCalls()).toHaveLength(0)
    expect(wrapper.emitted('cancelled')).toBeUndefined()
  })

  it('cancels once with the typed reason and reports the answer', async () => {
    mockEndpoints({ [`POST ${CANCEL_PATH}`]: { status: 200, body: settled } })
    const wrapper = mountDialog()

    await typeReason(wrapper, `  ${REASON}  `)
    await confirm(wrapper)

    expect(fetchCalls()).toHaveLength(1)
    expect(fetchCalls()[0]?.[0]).toBe(CANCEL_PATH)
    expect(cancelBodies()).toEqual([JSON.stringify({ reason: REASON })])
    expect(wrapper.emitted('cancelled')).toEqual([[settled]])
    expect(wrapper.find('.refunds-pending').exists()).toBe(false)
    expect(wrapper.get('.refunds-settled').text()).toContain('every refund is settled')
  })

  it('shows that the refunds are still in progress and keeps a retry action', async () => {
    mockEndpoints({ [`POST ${CANCEL_PATH}`]: { status: 202, body: pending } })
    const wrapper = mountDialog()

    await typeReason(wrapper, REASON)
    await confirm(wrapper)

    expect(fetchCalls()).toHaveLength(1)
    expect(wrapper.get('.refunds-pending').text()).toBe('refunds are still in progress, you can retry')
    expect(wrapper.emitted('cancelled')).toEqual([[pending]])

    await confirm(wrapper)

    expect(fetchCalls()).toHaveLength(2)
    expect(cancelBodies()).toEqual([
      JSON.stringify({ reason: REASON }),
      JSON.stringify({ reason: REASON }),
    ])
    expect(wrapper.get('button.confirm').text()).toBe('Retry cancellation')
  })

  it('keeps the dialog open while a cancellation is running so the service is called once', async () => {
    // The second click happens while the first call is still pending, so the button must be inert.
    let resolve!: (response: Response) => void
    const gate = new Promise<Response>((r) => {
      resolve = r
    })
    const spy = vi.spyOn(globalThis, 'fetch').mockImplementation(() => gate)
    const wrapper = mountDialog()

    await typeReason(wrapper, REASON)
    await wrapper.get('button.confirm').trigger('click')
    await wrapper.get('button.confirm').trigger('click')

    expect(spy).toHaveBeenCalledTimes(1)
    expect(wrapper.get('button.confirm').text()).toBe('Cancelling...')
    expect(wrapper.get('button.confirm').attributes('aria-busy')).toBe('true')
    resolve(asResponse(200, settled))
    await flushPromises()

    expect(spy).toHaveBeenCalledTimes(1)
    expect(wrapper.emitted('cancelled')).toEqual([[settled]])
  })

  it('shows the server message when cancelling is refused', async () => {
    mockEndpoints({
      [`POST ${CANCEL_PATH}`]: {
        status: 409,
        body: { title: 'Illegal Event Status Transition', detail: 'Only a published event can be cancelled', status: 409 },
      },
    })
    const wrapper = mountDialog()

    await typeReason(wrapper, REASON)
    await confirm(wrapper)

    expect(wrapper.get('.dialog-error').text()).toBe('Only a published event can be cancelled')
    expect(wrapper.find('.refunds-settled').exists()).toBe(false)
    expect(wrapper.emitted('cancelled')).toBeUndefined()
    expect(wrapper.find('button.confirm').exists()).toBe(true)
  })

  it('shows the availability fallback when the service cannot be reached', async () => {
    mockEndpoints({ [`POST ${CANCEL_PATH}`]: { status: 503 } })
    const wrapper = mountDialog()

    await typeReason(wrapper, REASON)
    await confirm(wrapper)

    expect(wrapper.get('.dialog-error').text()).toBe('Events are temporarily unavailable')
  })

  it('keeps the event when the organizer dismisses the dialog', async () => {
    mockEndpoints({})
    const wrapper = mountDialog()

    await wrapper.get('button.dismiss').trigger('click')

    expect(wrapper.emitted('closed')).toHaveLength(1)
    expect(fetchCalls()).toHaveLength(0)
  })

  it('opens as a labelled modal on the shared dialog shell', () => {
    mockEndpoints({})
    const wrapper = mountDialog()

    const dialog = wrapper.get('[role="dialog"]')
    expect(dialog.attributes('aria-modal')).toBe('true')
    expect(wrapper.get('.dialog-title').text()).toBe('Cancel Jazz Evening')
  })

  it('Escape dismisses the dialog without cancelling', async () => {
    mockEndpoints({})
    const wrapper = mountDialog()

    await wrapper.get('[role="dialog"]').trigger('keydown', { key: 'Escape' })

    expect(wrapper.emitted('closed')).toHaveLength(1)
    expect(wrapper.emitted('cancelled')).toBeUndefined()
    expect(fetchCalls()).toHaveLength(0)
  })
})
