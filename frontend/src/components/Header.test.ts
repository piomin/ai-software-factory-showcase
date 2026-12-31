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

  it('marks the current route in the navigation and no other link', async () => {
    signInAs('CUSTOMER')
    await router.replace('/my-reservations')

    const wrapper = mountHeader()

    const current = wrapper.get('a.my-reservations')
    expect(current.attributes('aria-current')).toBe('page')
    expect(current.classes()).toContain('is-current')
    const events = wrapper.get('a.nav-events')
    expect(events.attributes('aria-current')).toBeUndefined()
    expect(events.classes()).not.toContain('is-current')
  })

  it('marks the events link on the home screen', () => {
    const wrapper = mountHeader()

    expect(wrapper.get('a.nav-events').attributes('aria-current')).toBe('page')
  })

  it('marks the reservations link while a reservation detail page is open', async () => {
    signInAs('CUSTOMER')
    await router.replace('/my-reservations/42')

    const wrapper = mountHeader()

    expect(wrapper.get('a.my-reservations').attributes('aria-current')).toBe('page')
  })

  it('opens the account menu from the trigger and closes it again with Escape', async () => {
    signInWithProfile()

    const wrapper = mountHeader()
    const trigger = wrapper.get('button.account-toggle')
    expect(trigger.attributes('aria-expanded')).toBe('false')
    expect(wrapper.get('#account-menu').attributes('style')).toContain('display: none')

    await trigger.trigger('click')
    expect(trigger.attributes('aria-expanded')).toBe('true')
    expect(wrapper.get('#account-menu').attributes('style') ?? '').not.toContain('display: none')
    expect(wrapper.get('#account-menu').text()).toContain('ada@example.com')

    await wrapper.get('header').trigger('keydown', { key: 'Escape' })
    expect(trigger.attributes('aria-expanded')).toBe('false')
    expect(wrapper.get('#account-menu').attributes('style')).toContain('display: none')
  })

  it('keeps organizer links out of the header for a customer, also inside the account menu', async () => {
    signInAs('CUSTOMER')

    const wrapper = mountHeader()
    await wrapper.get('button.account-toggle').trigger('click')

    expect(wrapper.findAll('a.my-events')).toHaveLength(0)
    expect(wrapper.text()).not.toContain('My events')
  })

  it('offers the organizer area exactly once to an organizer', () => {
    signInAs('ORGANIZER')

    const wrapper = mountHeader()

    expect(wrapper.findAll('a.my-events')).toHaveLength(1)
  })

  it('collapses the navigation behind a menu that closes after navigating', async () => {
    signInAs('CUSTOMER')

    const wrapper = mountHeader()
    const navTrigger = wrapper.get('button.nav-toggle')
    expect(navTrigger.attributes('aria-expanded')).toBe('false')
    expect(navTrigger.attributes('aria-controls')).toBe('primary-nav')

    await navTrigger.trigger('click')
    expect(navTrigger.attributes('aria-expanded')).toBe('true')

    await wrapper.get('a.my-reservations').trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/my-reservations')
    expect(navTrigger.attributes('aria-expanded')).toBe('false')
  })

  it('closes the mobile navigation with Escape', async () => {
    const wrapper = mountHeader()
    await wrapper.get('button.nav-toggle').trigger('click')
    expect(wrapper.get('button.nav-toggle').attributes('aria-expanded')).toBe('true')

    await wrapper.get('header').trigger('keydown', { key: 'Escape' })

    expect(wrapper.get('button.nav-toggle').attributes('aria-expanded')).toBe('false')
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
