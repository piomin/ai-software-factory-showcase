import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import CheckInView from './CheckInView.vue'
import checkInViewSource from './CheckInView.vue?raw'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import {
  declarationsBeyondInteractionCap,
  declarationsWithDelay,
  hasInstantChangeFallback,
  stylesOf,
} from '../styles/reducedMotion'
import type { OrganizerTicketList } from '../api/tickets'

const TOKEN_KEY = 'auth.token'
const ROLE_KEY = 'auth.role'
const EVENT_ID = 4
const CHECK_IN_PATH = `/api/events/${EVENT_ID}/check-in`
const TICKETS_PATH = `/api/events/${EVENT_ID}/tickets`
const CHECK_IN_ROUTE = `/my-events/${EVENT_ID}/check-in`

/** First check-in time of a ticket that was scanned before; only the problem detail names it. */
const FIRST_CHECK_IN = '2026-06-01T16:00:00'

const roster: OrganizerTicketList = {
  issued: 3,
  checkedIn: 0,
  remaining: 3,
  tickets: [
    { guestName: 'Ana Kowalska', seat: 'A12', status: 'VALID', checkedInAt: null },
    { guestName: 'Jan Nowak', seat: null, status: 'USED', checkedInAt: `${FIRST_CHECK_IN}Z` },
    { guestName: 'Ola Skarbek', seat: 'B3', status: 'VOID', checkedInAt: null },
  ],
}

const rosterAfterAdmission: OrganizerTicketList = {
  issued: 3,
  checkedIn: 1,
  remaining: 2,
  tickets: [
    { guestName: 'Ana Kowalska', seat: 'A12', status: 'USED', checkedInAt: '2026-06-01T18:05:00Z' },
    { guestName: 'Jan Nowak', seat: null, status: 'USED', checkedInAt: `${FIRST_CHECK_IN}Z` },
    { guestName: 'Ola Skarbek', seat: 'B3', status: 'VOID', checkedInAt: null },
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

/** Stubs `fetch` per `<METHOD> <path>`; a list of replies is consumed call by call, else 404s. */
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

function problem(title: string, detail: string, status: number): Reply {
  return { status, body: { title, detail, status } }
}

function signInAsOrganizer(): void {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-organizer')
  sessionStorage.setItem(ROLE_KEY, 'ORGANIZER')
  resetAuth()
}

/** Mounted into the document so focus assertions on `document.activeElement` mean something. */
async function mountAt(path = CHECK_IN_ROUTE): Promise<VueWrapper> {
  await router.replace(path)
  const wrapper = mount(CheckInView, { global: { plugins: [router] }, attachTo: document.body })
  await flushPromises()
  return wrapper
}

/** Types like a keyboard-wedge scanner does: one character per keystroke, then Enter. */
async function scan(wrapper: VueWrapper, code: string): Promise<void> {
  const input = wrapper.get<HTMLInputElement>('.code-input')
  for (const character of code) {
    await input.setValue(input.element.value + character)
  }
  await input.trigger('keydown.enter')
  await flushPromises()
}

function focusedIsCodeField(wrapper: VueWrapper): boolean {
  return document.activeElement === wrapper.get('.code-input').element
}

describe('CheckInView', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    signInAsOrganizer()
    await router.replace('/')
  })

  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('focuses the code field on open and shows the counters and roster', async () => {
    mockEndpoints({ [`GET ${TICKETS_PATH}`]: { status: 200, body: roster } })

    const wrapper = await mountAt()

    expect(focusedIsCodeField(wrapper)).toBe(true)
    expect(wrapper.get('.counter-issued').text()).toBe('3')
    expect(wrapper.get('.counter-checked-in').text()).toBe('0')
    expect(wrapper.get('.counter-remaining').text()).toBe('3')
    const rows = wrapper.findAll('.ticket-row')
    expect(rows).toHaveLength(3)
    expect(rows.map((row) => row.find('.guest').text())).toEqual([
      'Ana Kowalska',
      'Jan Nowak',
      'Ola Skarbek',
    ])
    expect(rows.map((row) => row.find('.seat').text())).toEqual(['A12', '-', 'B3'])
    expect(rows.map((row) => row.find('.status').text())).toEqual(['VALID', 'USED', 'VOID'])
    expect(requestedCalls()).toEqual([`GET ${TICKETS_PATH}`])
  })

  it('checks in a scanner burst on Enter once, clears and refocuses the field, and reloads the counters', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: [
        { status: 200, body: roster },
        { status: 200, body: rosterAfterAdmission },
      ],
      [`POST ${CHECK_IN_PATH}`]: {
        status: 200,
        body: { guestName: 'Ana Kowalska', seat: 'A12', checkedInAt: '2026-06-01T18:05:00' },
      },
    })

    const wrapper = await mountAt()
    await scan(wrapper, 'TKT-4F7Q')
    // A second Enter while the first check-in is still running (or right after the code is cleared)
    // must not send the same scan twice.
    await wrapper.get('.code-input').trigger('keydown.enter')
    await flushPromises()

    expect(requestedCalls()).toEqual([
      `GET ${TICKETS_PATH}`,
      `POST ${CHECK_IN_PATH}`,
      `GET ${TICKETS_PATH}`,
    ])
    expect(wrapper.get('.check-in-result').text()).toBe('Admitted: Ana Kowalska - A12')
    expect(wrapper.get<HTMLInputElement>('.code-input').element.value).toBe('')
    expect(focusedIsCodeField(wrapper)).toBe(true)
    expect(wrapper.get('.counter-checked-in').text()).toBe('1')
    expect(wrapper.get('.counter-remaining').text()).toBe('2')
  })

  it('checks in a pasted code submitted through the form', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: {
        status: 200,
        body: { guestName: 'Jan Nowak', seat: null, checkedInAt: '2026-06-01T18:07:00' },
      },
    })

    const wrapper = await mountAt()
    await wrapper.get('.code-input').setValue('TKT-9ZKD')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(requestedCalls()).toEqual([
      `GET ${TICKETS_PATH}`,
      `POST ${CHECK_IN_PATH}`,
      `GET ${TICKETS_PATH}`,
    ])
    expect(wrapper.get('.check-in-result').text()).toBe('Admitted: Jan Nowak - no seat')
    expect(wrapper.get<HTMLInputElement>('.code-input').element.value).toBe('')
    expect(focusedIsCodeField(wrapper)).toBe(true)
  })

  it('announces the answer in an assertive live region that is there before the first scan', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: {
        status: 200,
        body: { guestName: 'Ana Kowalska', seat: 'A12', checkedInAt: '2026-06-01T18:05:00' },
      },
    })

    const wrapper = await mountAt()
    const region = wrapper.get('.check-in-result')
    expect(region.attributes('aria-live')).toBe('assertive')
    expect(region.text()).toBe('')

    await scanCode(wrapper, 'TKT-4F7Q')

    expect(wrapper.get('.check-in-result').attributes('aria-live')).toBe('assertive')
    expect(wrapper.get('.check-in-result').text()).toBe('Admitted: Ana Kowalska - A12')
  })

  it('pulls focus back to the code field after a result even when the organizer clicked away', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: [
        {
          status: 200,
          body: { guestName: 'Ana Kowalska', seat: 'A12', checkedInAt: '2026-06-01T18:05:00' },
        },
        problem('Ticket Voided', 'ticket has been voided and can no longer be checked in', 409),
      ],
    })

    const wrapper = await mountAt()
    const blurredInput = () => {
      wrapper.get<HTMLInputElement>('.code-input').element.blur()
      expect(document.activeElement).not.toBe(wrapper.get('.code-input').element)
    }

    blurredInput()
    await scanCode(wrapper, 'TKT-4F7Q')
    expect(wrapper.get('.check-in-result').text()).toBe('Admitted: Ana Kowalska - A12')
    expect(document.activeElement).toBe(wrapper.get('.code-input').element)

    blurredInput()
    await scanCode(wrapper, 'TKT-0002')
    expect(wrapper.get('.check-in-result').text()).toBe('Ticket voided - no admission')
    expect(document.activeElement).toBe(wrapper.get('.code-input').element)
  })

  it('names the first check-in time of a ticket that was already used and keeps the counters', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: problem(
        'Ticket Already Checked In',
        `ticket was already checked in at ${FIRST_CHECK_IN} UTC`,
        409,
      ),
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-0001')

    expect(wrapper.get('.check-in-result').text()).toBe(
      `Ticket was already checked in at ${FIRST_CHECK_IN} UTC`,
    )
    expectFieldClearedAndFocused(wrapper)
    expect(requestedCalls()).toEqual([`GET ${TICKETS_PATH}`, `POST ${CHECK_IN_PATH}`])
  })

  it('reports a voided ticket as refused and keeps the counters', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: problem(
        'Ticket Voided',
        'ticket has been voided and can no longer be checked in',
        409,
      ),
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-0002')

    expect(wrapper.get('.check-in-result').text()).toBe('Ticket voided - no admission')
    expectFieldClearedAndFocused(wrapper)
    expect(requestedCalls()).toEqual([`GET ${TICKETS_PATH}`, `POST ${CHECK_IN_PATH}`])
  })

  it('reports an unknown code as not found without saying whether it exists', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: problem('Ticket Not Found', 'ticket not found for this event', 404),
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-0003')

    expect(wrapper.get('.check-in-result').text()).toBe('Ticket not found - no admission')
    expectFieldClearedAndFocused(wrapper)
    expect(requestedCalls()).toEqual([`GET ${TICKETS_PATH}`, `POST ${CHECK_IN_PATH}`])
  })

  it('reports a scan outside the check-in window in the words of the service', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: [
        problem('Check-in Window', 'the check-in window for this event has closed', 409),
        problem('Check-in Window', 'the check-in window for this event is not open yet', 409),
      ],
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-0004')

    expect(wrapper.get('.check-in-result').text()).toBe(
      'The check-in window for this event has closed',
    )
    expectFieldClearedAndFocused(wrapper)

    await scanCode(wrapper, 'TKT-0004')

    expect(wrapper.get('.check-in-result').text()).toBe(
      'The check-in window for this event is not open yet',
    )
    expectFieldClearedAndFocused(wrapper)
    expect(requestedCalls()).toEqual([
      `GET ${TICKETS_PATH}`,
      `POST ${CHECK_IN_PATH}`,
      `POST ${CHECK_IN_PATH}`,
    ])
  })

  it('shows the availability message when the check-in call fails and keeps the counters', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: problem('Service Unavailable', 'event-service is down', 503),
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-0005')

    expect(wrapper.get('.check-in-result').text()).toBe('Tickets are temporarily unavailable')
    expectFieldClearedAndFocused(wrapper)
    expect(requestedCalls()).toEqual([`GET ${TICKETS_PATH}`, `POST ${CHECK_IN_PATH}`])
  })

  it('refetches the counters after a successful scan only', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: [
        { status: 200, body: roster },
        { status: 200, body: rosterAfterAdmission },
      ],
      [`POST ${CHECK_IN_PATH}`]: [
        problem('Ticket Not Found', 'ticket not found for this event', 404),
        {
          status: 200,
          body: { guestName: 'Ana Kowalska', seat: 'A12', checkedInAt: '2026-06-01T18:05:00' },
        },
      ],
    })

    const wrapper = await mountAt()
    expect(requestedCalls()).toEqual([`GET ${TICKETS_PATH}`])

    await scanCode(wrapper, 'TKT-BAD')
    expect(requestedCalls()).toEqual([`GET ${TICKETS_PATH}`, `POST ${CHECK_IN_PATH}`])

    await scanCode(wrapper, 'TKT-GOOD')
    expect(requestedCalls()).toEqual([
      `GET ${TICKETS_PATH}`,
      `POST ${CHECK_IN_PATH}`,
      `POST ${CHECK_IN_PATH}`,
      `GET ${TICKETS_PATH}`,
    ])
    expect(wrapper.get('.counter-checked-in').text()).toBe('1')
  })

  it('sends nothing when Enter arrives with an empty field', async () => {
    mockEndpoints({ [`GET ${TICKETS_PATH}`]: { status: 200, body: roster } })

    const wrapper = await mountAt()
    await wrapper.get('.code-input').trigger('keydown.enter')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(requestedCalls()).toEqual([`GET ${TICKETS_PATH}`])
    expect(wrapper.get('.check-in-result').text()).toBe('')
    expect(focusedIsCodeField(wrapper)).toBe(true)
  })

  it('shows the no-access message instead of the scanner when the list answers 403', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: problem(
        'Forbidden',
        'only the organizer of the event may check tickets in',
        403,
      ),
    })

    const wrapper = await mountAt()

    expect(wrapper.get('.no-access-message').text()).toBe(
      'You do not have access to the check-in screen of this event.',
    )
    expect(wrapper.find('.code-input').exists()).toBe(false)
    expect(wrapper.find('.counter-issued').exists()).toBe(false)
  })

  it('shows the empty roster when the event has issued no tickets yet', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: { issued: 0, checkedIn: 0, remaining: 0, tickets: [] } },
    })

    const wrapper = await mountAt()

    expect(wrapper.get('.counter-remaining').text()).toBe('0')
    expect(wrapper.get('.empty').text()).toBe('No tickets have been issued for this event yet.')
    expect(wrapper.find('.ticket-table').exists()).toBe(false)
  })

  it('answers an admission with the admitted outcome, its check icon and its text (#307)', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: [
        { status: 200, body: roster },
        { status: 200, body: rosterAfterAdmission },
      ],
      [`POST ${CHECK_IN_PATH}`]: {
        status: 200,
        body: { guestName: 'Ana Kowalska', seat: 'A12', checkedInAt: '2026-06-01T18:05:00' },
      },
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-4F7Q')

    const result = wrapper.get('.check-in-result')
    expect(result.classes()).toContain('outcome-admitted')
    expect(result.text()).toBe('Admitted: Ana Kowalska - A12')
    expect(wrapper.get('.result-icon').attributes('data-icon')).toBe('check')
    expect(wrapper.get('.result-icon').find('svg').exists()).toBe(true)
  })

  it('replays the answer animation on the decorative icon and leaves the announced sentence alone (#313, 12.3)', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: [
        {
          status: 200,
          body: { guestName: 'Ana Kowalska', seat: 'A12', checkedInAt: '2026-06-01T18:05:00' },
        },
        problem('Ticket Voided', 'ticket has been voided and can no longer be checked in', 409),
      ],
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-4F7Q')

    const admittedIcon = wrapper.get('.result-icon').element
    expect(wrapper.get('.check-in-result').text()).toBe('Admitted: Ana Kowalska - A12')

    await scanCode(wrapper, 'TKT-0002')

    // One icon per answer, so the browser plays the entrance again instead of sitting on the
    // finished one - and the sentence the live region announces is untouched by it.
    expect(wrapper.get('.result-icon').element).not.toBe(admittedIcon)
    expect(wrapper.get('.result-icon').attributes('aria-hidden')).toBe('true')
    expect(wrapper.get('.check-in-result').text()).toBe('Ticket voided - no admission')

    const styles = stylesOf(checkInViewSource)
    expect(declarationsBeyondInteractionCap(styles, 'animation')).toEqual([])
    expect(declarationsWithDelay(styles)).toEqual([])
    expect(hasInstantChangeFallback(styles)).toBe(true)
  })

  it('answers an already used ticket with its own info icon and text, not colour only (#307)', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: problem(
        'Ticket Already Checked In',
        `ticket was already checked in at ${FIRST_CHECK_IN} UTC`,
        409,
      ),
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-0001')

    const result = wrapper.get('.check-in-result')
    expect(result.classes()).toContain('outcome-already-used')
    expect(result.text()).toBe(`Ticket was already checked in at ${FIRST_CHECK_IN} UTC`)
    expect(wrapper.get('.result-icon').attributes('data-icon')).toBe('info')
  })

  it('answers a voided ticket with its own danger icon and text, not colour only (#307)', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: problem(
        'Ticket Voided',
        'ticket has been voided and can no longer be checked in',
        409,
      ),
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-0002')

    const result = wrapper.get('.check-in-result')
    expect(result.classes()).toContain('outcome-void')
    expect(result.text()).toBe('Ticket voided - no admission')
    expect(wrapper.get('.result-icon').attributes('data-icon')).toBe('danger')
  })

  it('answers an unknown code with its own search icon and text, not colour only (#307)', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: problem('Ticket Not Found', 'ticket not found for this event', 404),
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-0003')

    const result = wrapper.get('.check-in-result')
    expect(result.classes()).toContain('outcome-not-found')
    expect(result.text()).toBe('Ticket not found - no admission')
    expect(wrapper.get('.result-icon').attributes('data-icon')).toBe('search')
  })

  it('answers a closed check-in window with its own warning icon and text (#307)', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: { status: 200, body: roster },
      [`POST ${CHECK_IN_PATH}`]: problem(
        'Check-in Window',
        'the check-in window for this event has closed',
        409,
      ),
    })

    const wrapper = await mountAt()
    await scanCode(wrapper, 'TKT-0004')

    const result = wrapper.get('.check-in-result')
    expect(result.classes()).toContain('outcome-closed')
    expect(result.text()).toBe('The check-in window for this event has closed')
    expect(wrapper.get('.result-icon').attributes('data-icon')).toBe('warning')
  })

  it('shows the arrivals progress bar and moves it only after an admission (#307)', async () => {
    mockEndpoints({
      [`GET ${TICKETS_PATH}`]: [
        { status: 200, body: roster },
        { status: 200, body: rosterAfterAdmission },
      ],
      [`POST ${CHECK_IN_PATH}`]: [
        problem('Ticket Not Found', 'ticket not found for this event', 404),
        {
          status: 200,
          body: { guestName: 'Ana Kowalska', seat: 'A12', checkedInAt: '2026-06-01T18:05:00' },
        },
      ],
    })

    const wrapper = await mountAt()
    const bar = wrapper.get('.arrivals-bar')
    expect(bar.attributes('role')).toBe('progressbar')
    expect(bar.attributes('aria-valuenow')).toBe('0')

    await scanCode(wrapper, 'TKT-BAD')
    expect(wrapper.get('.arrivals-bar').attributes('aria-valuenow')).toBe('0')

    await scanCode(wrapper, 'TKT-GOOD')
    expect(wrapper.get('.arrivals-bar').attributes('aria-valuenow')).toBe('33')
    expect(wrapper.get('.arrivals-caption').text()).toBe('1 of 3 checked in')
  })

  it('refuses to scan or load when the address names no event', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(asResponse(404))

    const wrapper = await mountAt('/my-events/not-an-id/check-in')
    await wrapper.get('.code-input').setValue('TKT-0006')
    await wrapper.get('.code-input').trigger('keydown.enter')
    await flushPromises()

    expect(fetchSpy).not.toHaveBeenCalled()
    expect(wrapper.get('.list-error').text()).toBe('This check-in address does not name an event.')
    expect(wrapper.get('.check-in-result').text()).toBe('')
  })
})

/** Submits one code and waits for the answer to be rendered. */
async function scanCode(wrapper: VueWrapper, code: string): Promise<void> {
  await wrapper.get('.code-input').setValue(code)
  await wrapper.get('.code-input').trigger('keydown.enter')
  await flushPromises()
}

function expectFieldClearedAndFocused(wrapper: VueWrapper): void {
  expect(wrapper.get<HTMLInputElement>('.code-input').element.value).toBe('')
  expect(document.activeElement).toBe(wrapper.get('.code-input').element)
}
