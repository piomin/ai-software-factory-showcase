import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import LoginView from './LoginView.vue'
import { router } from '../router'
import { resetAuth, useAuth } from '../composables/useAuth'
import type { AuthResult } from '../api/auth'
import type { Event } from '../api/events'
// A successful login redirects to the event list (the default target); it is code-split, so load it
// into the worker's module cache or the awaited redirect could never finish.
import './EventListView.vue'

const TOKEN_KEY = 'auth.token'
const authResult: AuthResult = { token: 'jwt-signed-in', expiresInSeconds: 3600, displayName: 'Ada Lovelace' }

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

/**
 * The view fires one artwork request on mount (`GET /api/events`); the shared `fetch` mock answers per
 * URL so the artwork call and any login/other call never interfere.
 */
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
  return mount(LoginView, { global: { plugins: [router] } })
}

async function signInAttempt(wrapper: VueWrapper): Promise<void> {
  await wrapper.get('input[name="email"]').setValue('ada@example.com')
  await wrapper.get('input[name="password"]').setValue('secret1234')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

describe('LoginView', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    await router.replace('/login')
  })

  it('renders the featured poster from the fetched catalogue', async () => {
    mockFetchByPath({ '/api/events': { status: 200, body: [event(7, 'Jazz Night'), event(3, 'Rock Fest')] } })

    const wrapper = mountView()
    await flushPromises()

    const artwork = wrapper.get('[data-testid="auth-artwork"]')
    expect(artwork.attributes('data-state')).toBe('featured')
    expect(wrapper.find('[data-testid="event-poster"]').exists()).toBe(true)
    expect(artwork.text()).toContain('Rock Fest')
  })

  it('features the lowest event id so the poster is stable regardless of arrival order', async () => {
    mockFetchByPath({ '/api/events': { status: 200, body: [event(7, 'Jazz Night'), event(3, 'Rock Fest')] } })

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.get('[data-testid="auth-artwork"]').text()).toContain('Rock Fest')
    expect(wrapper.get('[data-testid="auth-artwork"]').text()).not.toContain('Jazz Night')
  })

  it('falls back to a static poster when the artwork fetch fails, and login still succeeds (9.2)', async () => {
    mockFetchByPath({
      '/api/events': { status: 503, body: { title: 'Service Unavailable', detail: 'event-service is down', status: 503 } },
      '/api/accounts/login': { status: 200, body: authResult },
    })

    const wrapper = mountView()
    await flushPromises()

    const artwork = wrapper.get('[data-testid="auth-artwork"]')
    expect(artwork.attributes('data-state')).toBe('default')
    expect(artwork.attributes('aria-hidden')).toBe('true')
    expect(wrapper.find('.auth-artwork__caption').exists()).toBe(false)

    await signInAttempt(wrapper)

    expect(useAuth().token.value).toBe('jwt-signed-in')
    expect(sessionStorage.getItem(TOKEN_KEY)).toBe('jwt-signed-in')
  })

  it('renders the sign-in form in the layout so the screen works on a phone', () => {
    mockFetchByPath({ '/api/events': { status: 200, body: [] } })

    const wrapper = mountView()

    expect(wrapper.find('input[name="email"]').exists()).toBe(true)
    expect(wrapper.find('input[name="password"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="password-toggle"]').exists()).toBe(true)
  })
})
