import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import RegisterForm from './RegisterForm.vue'
import { router } from '../router'
import { resetAuth } from '../composables/useAuth'
import type { Account } from '../api/auth'

const DUPLICATE_EMAIL_MESSAGE = 'This e-mail address is already registered'
const MIN_LENGTH_MESSAGE = 'Password must be at least 8 characters'

const account: Account = { id: 7, email: 'ada@example.com', displayName: 'Ada Lovelace' }

interface Fields {
  email?: string
  displayName?: string
  password?: string
  confirmPassword?: string
}

function mockResponse(status: number, body: unknown): void {
  vi.mocked(globalThis.fetch).mockResolvedValue({
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
  } as Response)
}

function mountForm(): VueWrapper {
  return mount(RegisterForm, { global: { plugins: [router] } })
}

async function submitForm(wrapper: VueWrapper, fields: Fields): Promise<void> {
  await wrapper.get('input[name="email"]').setValue(fields.email ?? 'ada@example.com')
  await wrapper.get('input[name="displayName"]').setValue(fields.displayName ?? 'Ada Lovelace')
  await wrapper.get('input[name="password"]').setValue(fields.password ?? 'secret1234')
  await wrapper.get('input[name="confirmPassword"]').setValue(fields.confirmPassword ?? 'secret1234')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

function fetchCalls(): unknown[][] {
  return vi.mocked(globalThis.fetch).mock.calls
}

function lastBody(): string {
  const calls = fetchCalls()
  const [, init] = calls[calls.length - 1]
  return String((init as RequestInit).body)
}

describe('RegisterForm', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    vi.spyOn(globalThis, 'fetch')
    sessionStorage.clear()
    resetAuth()
    await router.replace('/register')
  })

  it('reports a password shorter than 8 characters without calling the account service', async () => {
    const wrapper = mountForm()

    await submitForm(wrapper, { password: 'passwor', confirmPassword: 'passwor' })

    expect(wrapper.text()).toContain(MIN_LENGTH_MESSAGE)
    expect(fetchCalls()).toHaveLength(0)
  })

  it('reports a malformed e-mail address without calling the account service', async () => {
    const wrapper = mountForm()

    await submitForm(wrapper, { email: 'ada at example.com' })

    expect(wrapper.text()).toContain('Please enter a valid e-mail address')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('reports a missing display name without calling the account service', async () => {
    const wrapper = mountForm()

    await submitForm(wrapper, { displayName: '   ' })

    expect(wrapper.text()).toContain('Please enter your display name')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('reports two different passwords without calling the account service', async () => {
    const wrapper = mountForm()

    await submitForm(wrapper, { confirmPassword: 'secret9999' })

    expect(wrapper.text()).toContain('Passwords do not match')
    expect(fetchCalls()).toHaveLength(0)
  })

  it('shows the duplicate e-mail message on a 409 response (1.4)', async () => {
    mockResponse(409, {
      title: 'Conflict',
      detail: 'An account with this e-mail address already exists',
      status: 409,
    })

    const wrapper = mountForm()
    await submitForm(wrapper, {})

    expect(fetchCalls()).toHaveLength(1)
    expect(fetchCalls()[0][0]).toBe('/api/accounts/register')
    expect(wrapper.get('.form-error').text()).toBe(DUPLICATE_EMAIL_MESSAGE)
    expect(wrapper.find('.confirmation').exists()).toBe(false)
  })

  it('registers a valid account and points to the login form (1.4)', async () => {
    mockResponse(201, account)

    const wrapper = mountForm()
    await submitForm(wrapper, {})

    expect(lastBody()).toBe(
      JSON.stringify({ email: 'ada@example.com', displayName: 'Ada Lovelace', password: 'secret1234' }),
    )
    expect(wrapper.get('.confirmation').text()).toContain('you can now log in')
    expect(wrapper.get('a.login-link').attributes('href')).toBe('/login')
    expect(wrapper.find('form').exists()).toBe(false)
  })

  it('keeps the redirect query on the confirmation login link', async () => {
    await router.replace('/register?redirect=/events/7/seats')
    mockResponse(201, account)

    const wrapper = mountForm()
    await submitForm(wrapper, {})

    expect(wrapper.get('a.login-link').attributes('href')).toBe('/login?redirect=/events/7/seats')
  })

  it.each([['https://evil.example'], ['//evil']])('drops the unsafe redirect %s from the login link', async (bad) => {
    await router.replace(`/register?redirect=${bad}`)
    mockResponse(201, account)

    const wrapper = mountForm()
    await submitForm(wrapper, {})

    expect(wrapper.get('a.login-link').attributes('href')).toBe('/login')
  })

  it('shows the password rules as a hint before the form is ever submitted (9.3)', () => {
    const wrapper = mountForm()

    expect(wrapper.get('#register-password-hint').text()).toContain('8 characters')
    expect(wrapper.find('.field-error').exists()).toBe(false)
  })

  it('offers a password visibility toggle on both password fields (9.3)', async () => {
    const wrapper = mountForm()
    const password = wrapper.get('input[name="password"]')
    const confirmPassword = wrapper.get('input[name="confirmPassword"]')
    expect(password.attributes('type')).toBe('password')
    expect(confirmPassword.attributes('type')).toBe('password')

    const toggles = wrapper.findAll('[data-testid="password-toggle"]')
    expect(toggles).toHaveLength(2)
    await toggles[0]?.trigger('click')
    await toggles[1]?.trigger('click')

    expect(password.attributes('type')).toBe('text')
    expect(confirmPassword.attributes('type')).toBe('text')
  })
})
