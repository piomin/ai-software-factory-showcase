import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { nextTick } from 'vue'

import CancelBookingDialog from './CancelBookingDialog.vue'
import { formatPln } from '../utils/formatPrice'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { Booking } from '../api/bookings'

const CANCEL_PATH = '/api/bookings/42/cancel'

const pendingPayment: Booking = {
  id: 42,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 3,
  status: 'PENDING_PAYMENT',
  amount: 389.97,
  expiresAt: '2025-07-20T10:15:00',
}

const confirmed: Booking = { ...pendingPayment, status: 'CONFIRMED', expiresAt: null }
const cancelledBooking: Booking = { ...pendingPayment, status: 'CANCELLED' }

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

const hosts: HTMLDivElement[] = []

function mountDialog(booking: Booking = pendingPayment): VueWrapper {
  // The shared dialog listens on `document`, so the tree has to live inside it for keyboard tests.
  const host = document.createElement('div')
  document.body.appendChild(host)
  hosts.push(host)
  return mount(CancelBookingDialog, { props: { booking }, attachTo: host, global: { plugins: [router], stubs: { teleport: true } } })
}

afterEach(() => {
  for (const host of hosts.splice(0, hosts.length)) {
    host.remove()
  }
})

async function confirm(wrapper: VueWrapper): Promise<void> {
  await wrapper.get('button.confirm').trigger('click')
  await flushPromises()
}

describe('CancelBookingDialog', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    await router.replace('/')
  })

  it('explains the released tickets of an unpaid reservation and sends nothing yet', async () => {
    mockEndpoints({})

    const wrapper = mountDialog()

    expect(wrapper.get('.cancel-summary').text()).toContain('releases the held tickets and nothing is charged')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('names the refund of a paid reservation', async () => {
    mockEndpoints({})

    const wrapper = mountDialog(confirmed)

    const summary = wrapper.get('.cancel-summary').text()
    expect(summary).toContain(formatPln(confirmed.amount))
    expect(summary).toContain('refunds')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('keeps the reservation and sends no request when dismissed', async () => {
    mockEndpoints({})

    const wrapper = mountDialog()
    await wrapper.get('button.dismiss').trigger('click')

    expect(wrapper.emitted('closed')).toHaveLength(1)
    expect(wrapper.emitted('cancelled')).toBeUndefined()
    expect(fetchCalls()).toHaveLength(0)
  })

  it('posts the cancellation on confirm and reports the cancelled booking', async () => {
    mockEndpoints({ [`POST ${CANCEL_PATH}`]: { status: 200, body: cancelledBooking } })

    const wrapper = mountDialog()
    await confirm(wrapper)

    expect(fetchCalls()).toHaveLength(1)
    expect(String((fetchCalls()[0][1] as RequestInit).method)).toBe('POST')
    expect(wrapper.emitted('cancelled')).toEqual([[cancelledBooking]])
    expect(wrapper.get('.cancel-confirmed').text()).toContain('cancelled')
    expect(wrapper.find('button.confirm').exists()).toBe(false)
    expect(wrapper.get('button.dismiss').text()).toBe('Close')
  })

  it('names the waiting cancel on the confirm button while the answer is outstanding', async () => {
    mockEndpoints({ [`POST ${CANCEL_PATH}`]: { status: 200, body: cancelledBooking } })

    let settleCancel!: (response: Response) => void
    const outstanding = new Promise<Response>((resolve) => {
      settleCancel = resolve
    })
    vi.mocked(globalThis.fetch).mockImplementation(() => outstanding)

    const wrapper = mountDialog()
    await wrapper.get('button.confirm').trigger('click')
    await nextTick()

    const confirmButton = wrapper.get('button.confirm')
    expect(confirmButton.text()).toBe('Cancelling...')
    expect(confirmButton.attributes('disabled')).toBeDefined()
    expect(confirmButton.attributes('aria-busy')).toBe('true')

    settleCancel(asResponse(200, cancelledBooking))
    await flushPromises()

    expect(wrapper.find('button.confirm').exists()).toBe(false)
    expect(wrapper.emitted('cancelled')).toEqual([[cancelledBooking]])
  })

  it('opens as a modal and Escape dismisses it without cancelling', async () => {
    mockEndpoints({})
    const wrapper = mountDialog()

    expect(wrapper.get('[role="dialog"]').attributes('aria-modal')).toBe('true')

    await wrapper.get('[role="dialog"]').trigger('keydown', { key: 'Escape' })

    expect(wrapper.emitted('closed')).toHaveLength(1)
    expect(wrapper.emitted('cancelled')).toBeUndefined()
    expect(fetchCalls()).toHaveLength(0)
  })

  it('shows the service problem text and keeps confirming possible on a 409', async () => {
    mockEndpoints({
      [`POST ${CANCEL_PATH}`]: {
        status: 409,
        body: {
          title: 'Conflict',
          detail: 'Reservation 42 is already cancelled, expired or refunded',
          status: 409,
        },
      },
    })

    const wrapper = mountDialog()
    await confirm(wrapper)

    expect(wrapper.get('.dialog-error').text()).toBe(
      'Reservation 42 is already cancelled, expired or refunded',
    )
    expect(wrapper.find('.cancel-confirmed').exists()).toBe(false)
    expect(wrapper.emitted('cancelled')).toBeUndefined()
    expect(wrapper.find('button.confirm').exists()).toBe(true)
    expect(fetchCalls()).toHaveLength(1)
  })

  it('falls back to the availability message when the service answers 503', async () => {
    mockEndpoints({
      [`POST ${CANCEL_PATH}`]: {
        status: 503,
        body: { title: 'Service Unavailable', detail: 'booking-service is down', status: 503 },
      },
    })

    const wrapper = mountDialog()
    await confirm(wrapper)

    expect(wrapper.get('.dialog-error').text()).toBe(
      'Cancelling is temporarily unavailable, please try again later',
    )
  })

  it('posts once when the confirm button is pressed while the answer is outstanding', async () => {
    const gate: { release: ((response: Response) => void) | null } = { release: null }
    vi.spyOn(globalThis, 'fetch').mockImplementation(() => {
      return new Promise<Response>((resolve) => {
        gate.release = resolve
      })
    })

    const wrapper = mountDialog()
    await wrapper.get('button.confirm').trigger('click')
    await wrapper.get('button.confirm').trigger('click')
    expect(fetchCalls()).toHaveLength(1)
    expect(wrapper.get('button.confirm').attributes('disabled')).toBeDefined()

    gate.release?.(asResponse(200, cancelledBooking))
    for (let attempt = 0; attempt < 3; attempt += 1) {
      await flushPromises()
    }

    expect(fetchCalls()).toHaveLength(1)
    expect(wrapper.emitted('cancelled')).toEqual([[cancelledBooking]])
  })
})
