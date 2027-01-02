import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import LoginForm from './LoginForm.vue'
import { router } from '../router'
import { resetAuth, useAuth } from '../composables/useAuth'
import type { AuthResult } from '../api/auth'
// The screens a successful login redirects to are code-split (N5), and a vitest worker cannot fetch
// a lazy chunk while a test runs, so the redirect these tests assert on would never finish. Loading
// them here puts them in the worker's module cache; production still ships them as separate chunks.
import '../views/MyReservationsView.vue'
import '../components/SeatMap.vue'

const TOKEN_KEY = 'auth.token'
const UNAVAILABLE_MESSAGE = 'Login is temporarily unavailable, please try again later'
const WRONG_CREDENTIALS = 'E-mail address or password is incorrect'

const authResult: AuthResult = { token: 'jwt-signed-in', expiresInSeconds: 3600, displayName: 'Ada Lovelace' }

function mockResponse(status: number, body: unknown): void {
  vi.spyOn(globalThis, 'fetch').mockResolvedValue({
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
  } as Response)
}

function mountForm(): VueWrapper {
  return mount(LoginForm, { global: { plugins: [router] } })
}

async function signInAttempt(wrapper: VueWrapper, password = 'secret1234'): Promise<void> {
  await wrapper.get('input[name="email"]').setValue('ada@example.com')
  await wrapper.get('input[name="password"]').setValue(password)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

describe('LoginForm', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    await router.replace('/login')
  })

  it('posts the credentials and shows the server detail for wrong credentials', async () => {
    mockResponse(401, { title: 'Invalid credentials', detail: WRONG_CREDENTIALS, status: 401 })

    const wrapper = mountForm()
    await signInAttempt(wrapper, 'wrong-password')

    expect(vi.mocked(globalThis.fetch).mock.calls).toHaveLength(1)
    expect(vi.mocked(globalThis.fetch).mock.calls[0][0]).toBe('/api/accounts/login')
    expect(wrapper.get('.form-error').text()).toBe(WRONG_CREDENTIALS)
    expect(router.currentRoute.value.path).toBe('/login')
    expect(useAuth().isAuthenticated.value).toBe(false)
  })

  it('keeps the generic message while the account is locked after repeated failures (2.3)', async () => {
    mockResponse(401, { title: 'Invalid credentials', detail: WRONG_CREDENTIALS, status: 401 })

    const wrapper = mountForm()
    await signInAttempt(wrapper, 'wrong-password')

    expect(wrapper.get('.form-error').text()).toBe(WRONG_CREDENTIALS)
    expect(wrapper.text()).not.toContain('locked')
  })

  it('shows the availability message when the account service answers 5xx (N4)', async () => {
    mockResponse(503, { title: 'Service Unavailable', detail: 'account-service is down', status: 503 })

    const wrapper = mountForm()
    await signInAttempt(wrapper)

    expect(wrapper.get('.form-error').text()).toBe(UNAVAILABLE_MESSAGE)
    expect(wrapper.text()).not.toContain('account-service')
    expect(router.currentRoute.value.path).toBe('/login')
  })

  it('shows the availability message on a network failure and keeps the session signed out (N4)', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'))

    const wrapper = mountForm()
    await signInAttempt(wrapper)

    expect(wrapper.get('.form-error').text()).toBe(UNAVAILABLE_MESSAGE)
    expect(useAuth().token.value).toBeNull()
    expect(sessionStorage.getItem(TOKEN_KEY)).toBeNull()
  })

  it('navigates to the redirect target after a successful login (6.2)', async () => {
    await router.replace('/login?redirect=/my-reservations')
    mockResponse(200, authResult)

    const wrapper = mountForm()
    await signInAttempt(wrapper)

    expect(router.currentRoute.value.path).toBe('/my-reservations')
    expect(useAuth().token.value).toBe('jwt-signed-in')
    expect(sessionStorage.getItem(TOKEN_KEY)).toBe('jwt-signed-in')
  })

  it('falls back to the event list when no redirect target was requested', async () => {
    mockResponse(200, authResult)

    const wrapper = mountForm()
    await signInAttempt(wrapper)

    expect(router.currentRoute.value.path).toBe('/')
  })

  it('ignores an unsafe redirect target', async () => {
    await router.replace('/login?redirect=//evil.example.com')
    mockResponse(200, authResult)

    const wrapper = mountForm()
    await signInAttempt(wrapper)

    expect(router.currentRoute.value.path).toBe('/')
  })

  it('carries the redirect query onto the register link', async () => {
    await router.replace('/login?redirect=/events/7/seats')

    const wrapper = mountForm()

    expect(wrapper.get('a.register-link').attributes('href')).toBe('/register?redirect=/events/7/seats')
  })

  it('lands on the seat map after logging in with a seat-map redirect', async () => {
    await router.replace('/login?redirect=/events/7/seats')
    mockResponse(200, authResult)

    const wrapper = mountForm()
    await signInAttempt(wrapper)

    expect(router.currentRoute.value.path).toBe('/events/7/seats')
  })

  it('drops an unsafe redirect from the register link', async () => {
    await router.replace('/login?redirect=https://evil.example')

    const wrapper = mountForm()

    expect(wrapper.get('a.register-link').attributes('href')).toBe('/register')
  })

  it('offers a password visibility toggle that flips the password input type (9.3)', async () => {
    const wrapper = mountForm()
    const input = wrapper.get('input[name="password"]')
    expect(input.attributes('type')).toBe('password')

    await wrapper.get('[data-testid="password-toggle"]').trigger('click')
    expect(input.attributes('type')).toBe('text')
  })
})
