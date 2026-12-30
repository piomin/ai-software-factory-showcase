import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

import Header from './Header.vue'
import { router } from '../router'
import { resetAuth, useAuth } from '../composables/useAuth'
import type { Profile, UserRole } from '../api/auth'

const TOKEN_KEY = 'auth.token'
const PROFILE_KEY = 'auth.profile'
const ROLE_KEY = 'auth.role'
const profile: Profile = { email: 'ada@example.com', displayName: 'Ada Lovelace' }

function signOut(): void {
  sessionStorage.clear()
  resetAuth()
}

function signInWithProfile(): void {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-signed-in')
  sessionStorage.setItem(PROFILE_KEY, JSON.stringify(profile))
  resetAuth()
}

function signInAs(role: UserRole | null): void {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-signed-in')
  sessionStorage.setItem(PROFILE_KEY, JSON.stringify(profile))
  if (role !== null) {
    sessionStorage.setItem(ROLE_KEY, role)
  }
  resetAuth()
}

function mountHeader() {
  return mount(Header, { global: { plugins: [router] } })
}

describe('Header', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    signOut()
    await router.replace('/')
  })

  it('shows a Log in link for a visitor', () => {
    const wrapper = mountHeader()

    expect(wrapper.text()).toContain('Log in')
    expect(wrapper.get('a.login').attributes('href')).toBe('/login')
    expect(wrapper.find('button.logout').exists()).toBe(false)
    expect(wrapper.find('a.profile').exists()).toBe(false)
    expect(wrapper.find('a.my-events').exists()).toBe(false)
    expect(wrapper.find('a.my-reservations').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('My reservations')
  })

  it('shows the display name and a logout button when signed in', () => {
    signInWithProfile()

    const wrapper = mountHeader()

    expect(wrapper.get('.display-name').text()).toBe('Ada Lovelace')
    expect(wrapper.get('button.logout').text()).toBe('Log out')
    expect(wrapper.find('a.login').exists()).toBe(false)
  })

  it('links to the profile page when signed in', () => {
    signInWithProfile()

    const wrapper = mountHeader()

    expect(wrapper.get('a.profile').attributes('href')).toBe('/profile')
    expect(wrapper.get('a.profile').text()).toBe('Profile')
  })

  it('links to the reservations for a signed-in customer without a role', () => {
    signInWithProfile()

    const wrapper = mountHeader()

    const link = wrapper.get('a.my-reservations')
    expect(link.text()).toBe('My reservations')
    expect(link.attributes('href')).toBe('/my-reservations')
  })

  it('updates from Log in to the signed-in header after the session is restored', async () => {
    const visitor = mountHeader()
    expect(visitor.text()).toContain('Log in')

    signInWithProfile()
    await flushPromises()

    expect(visitor.get('.display-name').text()).toBe('Ada Lovelace')
    expect(visitor.find('button.logout').exists()).toBe(true)
    expect(visitor.get('a.my-reservations').attributes('href')).toBe('/my-reservations')
  })

  it('hides the organizer area link from a signed-in customer', () => {
    signInAs('CUSTOMER')

    const wrapper = mountHeader()

    expect(wrapper.find('a.my-events').exists()).toBe(false)
    expect(wrapper.get('a.my-reservations').attributes('href')).toBe('/my-reservations')
    expect(wrapper.get('a.profile').attributes('href')).toBe('/profile')
    expect(wrapper.find('button.logout').exists()).toBe(true)
  })

  it('shows the organizer area link only for an organizer', () => {
    signInAs('ORGANIZER')

    const wrapper = mountHeader()

    const link = wrapper.get('a.my-events')
    expect(link.text()).toBe('My events')
    expect(link.attributes('href')).toBe('/my-events')
    expect(wrapper.get('a.my-reservations').attributes('href')).toBe('/my-reservations')
  })

  it('clears the token and returns to / on logout', async () => {
    signInWithProfile()
    await router.replace('/profile')
    const wrapper = mountHeader()

    vi.spyOn(globalThis, 'fetch').mockResolvedValue({ ok: true, status: 204, json: async () => null } as Response)

    await wrapper.get('button.logout').trigger('click')
    await flushPromises()

    expect(useAuth().token.value).toBeNull()
    expect(sessionStorage.getItem(TOKEN_KEY)).toBeNull()
    expect(router.currentRoute.value.path).toBe('/')
  })
})
