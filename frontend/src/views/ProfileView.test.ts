import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'

import ProfileView from './ProfileView.vue'
import Header from '../components/Header.vue'
import { router } from '../router'
import { resetAuth, useAuth } from '../composables/useAuth'
import type { Profile } from '../api/auth'

const TOKEN_KEY = 'auth.token'
const PROFILE_KEY = 'auth.profile'
const PROFILE_PATH = '/api/accounts/me'
const PASSWORD_PATH = '/api/accounts/me/password'

const profile: Profile = { email: 'ada@example.com', displayName: 'Ada Lovelace' }
const renamed: Profile = { email: 'ada@example.com', displayName: 'Ada L.' }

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

function requests(): string[] {
  return vi.mocked(globalThis.fetch).mock.calls.map(([input, init]) => `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`)
}

async function signInAtProfile(): Promise<void> {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-signed-in')
  resetAuth()
  await router.replace('/profile')
}

function mountProfile() {
  return mount(ProfileView, { global: { plugins: [router] } })
}

describe('ProfileView', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
    await router.replace('/')
  })

  it('renders the e-mail and display name returned by the profile endpoint', async () => {
    await signInAtProfile()
    mockEndpoints({ 'GET /api/accounts/me': { status: 200, body: profile } })

    const wrapper = mountProfile()
    await flushPromises()

    expect(requests()).toContain('GET /api/accounts/me')
    expect(wrapper.get('.account-details .email').text()).toBe('ada@example.com')
    expect(wrapper.get('.account-details .display-name').text()).toBe('Ada Lovelace')
  })

  it('renders the server failure when the profile cannot be loaded', async () => {
    await signInAtProfile()
    mockEndpoints({
      'GET /api/accounts/me': { status: 503, body: { title: 'Service Unavailable', detail: 'account-service is down', status: 503 } },
    })

    const wrapper = mountProfile()
    await flushPromises()

    expect(wrapper.get('.load-error').text()).toBe('Accounts are temporarily unavailable')
    expect(wrapper.find('.account-details').exists()).toBe(false)
  })

  it('refuses a too-short new password without calling fetch', async () => {
    await signInAtProfile()
    mockEndpoints({ 'GET /api/accounts/me': { status: 200, body: profile } })
    const wrapper = mountProfile()
    await flushPromises()
    vi.mocked(globalThis.fetch).mockClear()

    await wrapper.get('#currentPassword').setValue('secret1234')
    await wrapper.get('#newPassword').setValue('short')
    await wrapper.get('#confirmPassword').setValue('short')
    await wrapper.get('form.password-form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.password-section .field-error').text()).toBe('New password must be at least 8 characters')
    expect(vi.mocked(globalThis.fetch)).not.toHaveBeenCalled()
  })

  it('refuses a mismatched confirmation without calling fetch', async () => {
    await signInAtProfile()
    mockEndpoints({ 'GET /api/accounts/me': { status: 200, body: profile } })
    const wrapper = mountProfile()
    await flushPromises()
    vi.mocked(globalThis.fetch).mockClear()

    await wrapper.get('#newPassword').setValue('secret1234')
    await wrapper.get('#confirmPassword').setValue('secret1235')
    await wrapper.get('form.password-form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.password-section .field-error').text()).toBe('Passwords do not match')
    expect(vi.mocked(globalThis.fetch)).not.toHaveBeenCalled()
  })

  it('shows the server detail when the current password is wrong', async () => {
    await signInAtProfile()
    mockEndpoints({
      'GET /api/accounts/me': { status: 200, body: profile },
      'PUT /api/accounts/me/password': {
        status: 403,
        body: { title: 'Forbidden', detail: 'Current password is not correct', status: 403 },
      },
    })
    const wrapper = mountProfile()
    await flushPromises()

    await wrapper.get('#currentPassword').setValue('wrong-password')
    await wrapper.get('#newPassword').setValue('secret5678')
    await wrapper.get('#confirmPassword').setValue('secret5678')
    await wrapper.get('form.password-form').trigger('submit')
    await flushPromises()

    expect(requests()).toContain('PUT /api/accounts/me/password')
    expect(wrapper.get('.password-section .field-error').text()).toBe('Current password is not correct')
    expect(wrapper.find('.password-section .password-saved').exists()).toBe(false)
  })

  it('changes the password on the server once the input is valid', async () => {
    await signInAtProfile()
    mockEndpoints({
      'GET /api/accounts/me': { status: 200, body: profile },
      'PUT /api/accounts/me/password': { status: 204 },
    })
    const wrapper = mountProfile()
    await flushPromises()

    await wrapper.get('#currentPassword').setValue('secret1234')
    await wrapper.get('#newPassword').setValue('secret5678')
    await wrapper.get('#confirmPassword').setValue('secret5678')
    await wrapper.get('form.password-form').trigger('submit')
    await flushPromises()

    expect(requests()).toContain('PUT /api/accounts/me/password')
    expect(wrapper.get('.password-section .password-saved').text()).toBe('Password updated')
    expect((wrapper.get('#currentPassword').element as HTMLInputElement).value).toBe('')
    expect(wrapper.find('.password-section .field-error').exists()).toBe(false)
  })

  it('refuses a blank display name without calling fetch', async () => {
    await signInAtProfile()
    mockEndpoints({ 'GET /api/accounts/me': { status: 200, body: profile } })
    const wrapper = mountProfile()
    await flushPromises()
    vi.mocked(globalThis.fetch).mockClear()

    await wrapper.get('#displayName').setValue('   ')
    await wrapper.get('form.display-name-form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.name-section .field-error').text()).toBe('Display name is required')
    expect(vi.mocked(globalThis.fetch)).not.toHaveBeenCalled()
  })

  it('refuses a display name longer than 80 characters without calling fetch', async () => {
    await signInAtProfile()
    mockEndpoints({ 'GET /api/accounts/me': { status: 200, body: profile } })
    const wrapper = mountProfile()
    await flushPromises()
    vi.mocked(globalThis.fetch).mockClear()

    await wrapper.get('#displayName').setValue('a'.repeat(81))
    await wrapper.get('form.display-name-form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.name-section .field-error').text()).toBe('Display name must be at most 80 characters')
    expect(vi.mocked(globalThis.fetch)).not.toHaveBeenCalled()
  })

  it('updates the profile view and the header after a successful rename', async () => {
    await signInAtProfile()
    mockEndpoints({
      'GET /api/accounts/me': { status: 200, body: profile },
      'PATCH /api/accounts/me': { status: 200, body: renamed },
    })

    const header = mount(Header, { global: { plugins: [router] } })
    const wrapper = mountProfile()
    await flushPromises()
    expect(header.get('.display-name').text()).toBe('Ada Lovelace')

    await wrapper.get('#displayName').setValue('Ada L.')
    await wrapper.get('form.display-name-form').trigger('submit')
    await flushPromises()

    expect(requests()).toContain('PATCH /api/accounts/me')
    expect(wrapper.get('.account-details .display-name').text()).toBe('Ada L.')
    expect(wrapper.get('.name-section .name-saved').text()).toBe('Display name updated')
    expect(header.get('.display-name').text()).toBe('Ada L.')
    expect(useAuth().profile.value).toEqual(renamed)
    expect(sessionStorage.getItem(PROFILE_KEY)).toBe(JSON.stringify(renamed))
  })

  it('names the waiting save on its button while the answer is outstanding', async () => {
    await signInAtProfile()
    let settleSave!: (response: Response) => void
    const outstanding = new Promise<Response>((resolve) => {
      settleSave = resolve
    })
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const key = `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`
      if (key === 'PATCH /api/accounts/me') {
        return outstanding
      }
      return asResponse(200, profile)
    })

    const wrapper = mountProfile()
    await flushPromises()

    await wrapper.get('#displayName').setValue('Ada L.')
    await wrapper.get('form.display-name-form').trigger('submit')
    await nextTick()

    const save = wrapper.get('button.save-name')
    expect(save.text()).toBe('Saving...')
    expect(save.attributes('disabled')).toBeDefined()
    expect(wrapper.find('.name-saved').exists()).toBe(false)

    settleSave(asResponse(200, renamed))
    await flushPromises()

    expect(wrapper.get('button.save-name').text()).toBe('Save display name')
    expect(wrapper.get('.name-saved').text()).toBe('Display name updated')
  })

  it('names the waiting password change on its button while the answer is outstanding', async () => {
    await signInAtProfile()
    let settleSave!: (response: Response) => void
    const outstanding = new Promise<Response>((resolve) => {
      settleSave = resolve
    })
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const key = `${(init?.method ?? 'GET').toUpperCase()} ${String(input)}`
      if (key === 'PUT /api/accounts/me/password') {
        return outstanding
      }
      return asResponse(200, profile)
    })

    const wrapper = mountProfile()
    await flushPromises()

    await wrapper.get('#currentPassword').setValue('secret1234')
    await wrapper.get('#newPassword').setValue('secret5678')
    await wrapper.get('#confirmPassword').setValue('secret5678')
    await wrapper.get('form.password-form').trigger('submit')
    await nextTick()

    const save = wrapper.get('button.save-password')
    expect(save.text()).toBe('Saving...')
    expect(save.attributes('disabled')).toBeDefined()
    expect(wrapper.find('.password-saved').exists()).toBe(false)

    settleSave(asResponse(204, undefined))
    await flushPromises()

    expect(wrapper.get('button.save-password').text()).toBe('Change password')
    expect(wrapper.get('.password-saved').text()).toBe('Password updated')
  })

  it('keeps the session profile untouched when the rename is rejected', async () => {
    await signInAtProfile()
    sessionStorage.setItem(PROFILE_KEY, JSON.stringify(profile))
    resetAuth()
    mockEndpoints({
      'GET /api/accounts/me': { status: 200, body: profile },
      'PATCH /api/accounts/me': {
        status: 400,
        body: { title: 'Bad Request', detail: 'displayName must not be blank', status: 400 },
      },
    })

    const wrapper = mountProfile()
    await flushPromises()

    await wrapper.get('#displayName').setValue('Ada L.')
    await wrapper.get('form.display-name-form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.name-section .field-error').text()).toBe('displayName must not be blank')
    expect(wrapper.find('.name-section .name-saved').exists()).toBe(false)
    expect(useAuth().profile.value).toEqual(profile)
  })

  it('shows the password rules before any submit and offers a toggle on every password field (9.3)', async () => {
    await signInAtProfile()
    mockEndpoints({ 'GET /api/accounts/me': { status: 200, body: profile } })

    const wrapper = mountProfile()
    await flushPromises()

    expect(wrapper.get('#newPassword-hint').text()).toContain('8 characters')
    expect(wrapper.find('.password-section .field-error').exists()).toBe(false)

    const toggles = wrapper.findAll('.password-section [data-testid="password-toggle"]')
    expect(toggles).toHaveLength(3)
    const newPassword = wrapper.get('#newPassword')
    expect(newPassword.attributes('type')).toBe('password')
    await toggles[1]?.trigger('click')
    expect(newPassword.attributes('type')).toBe('text')
  })
})
