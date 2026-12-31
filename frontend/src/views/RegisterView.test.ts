import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import RegisterView from './RegisterView.vue'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { Event } from '../api/events'

function event(id: number, name: string): Event {
  return {
    id,
    name,
    venue: 'Arena',
    city: 'Amsterdam',
    description: 'A night of tickets',
    date: '2026-05-01T20:00:00Z',
    status: 'PUBLISHED',
    availableTickets: 100,
    price: 42,
  }
}

function mockFetchByPath(routes: Record<string, { status: number; body: unknown }>): void {
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: RequestInfo | URL) => {
    const url = String(input)
    const match = Object.entries(routes).find(([path]) => url.startsWith(path))
    const status = match?.[1].status ?? 500
    const body = match?.[1].body ?? null
    return { ok: status >= 200 && status < 300, status, json: async () => body } as Response
  })
}

function mountView(): VueWrapper {
  return mount(RegisterView, { global: { plugins: [router] } })
}

async function registerAttempt(wrapper: VueWrapper): Promise<void> {
  await wrapper.get('input[name="email"]').setValue('ada@example.com')
  await wrapper.get('input[name="displayName"]').setValue('Ada Lovelace')
  await wrapper.get('input[name="password"]').setValue('secret1234')
  await wrapper.get('input[name="confirmPassword"]').setValue('secret1234')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

describe('RegisterView', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    await router.replace('/register')
  })

  it('renders the featured poster from the fetched catalogue', async () => {
    mockFetchByPath({ '/api/events': { status: 200, body: [event(9, 'Opera Gala'), event(4, 'Rock Fest')] } })

    const wrapper = mountView()
    await flushPromises()

    const artwork = wrapper.get('[data-testid="auth-artwork"]')
    expect(artwork.attributes('data-state')).toBe('featured')
    expect(wrapper.find('[data-testid="event-poster"]').exists()).toBe(true)
    expect(artwork.text()).toContain('Rock Fest')
  })

  it('falls back to a static poster when the artwork fetch fails, and registering still succeeds (9.2)', async () => {
    mockFetchByPath({
      '/api/events': { status: 503, body: { title: 'Service Unavailable', detail: 'event-service is down', status: 503 } },
      '/api/accounts/register': { status: 201, body: null },
    })

    const wrapper = mountView()
    await flushPromises()

    const artwork = wrapper.get('[data-testid="auth-artwork"]')
    expect(artwork.attributes('data-state')).toBe('default')
    expect(artwork.attributes('aria-hidden')).toBe('true')

    await registerAttempt(wrapper)

    expect(wrapper.find('.confirmation').exists()).toBe(true)
    expect(wrapper.find('.form-error').exists()).toBe(false)
  })

  it('shows the password rules before the form is submitted (9.3)', () => {
    mockFetchByPath({ '/api/events': { status: 200, body: [] } })

    const wrapper = mountView()

    expect(wrapper.get('#register-password-hint').text()).toContain('8 characters')
    expect(wrapper.find('.field-error').exists()).toBe(false)
  })

  it('renders the registration fields so the screen works on a phone', () => {
    mockFetchByPath({ '/api/events': { status: 200, body: [] } })

    const wrapper = mountView()

    expect(wrapper.find('input[name="email"]').exists()).toBe(true)
    expect(wrapper.find('input[name="displayName"]').exists()).toBe(true)
    expect(wrapper.findAll('[data-testid="password-toggle"]')).toHaveLength(2)
  })
})
