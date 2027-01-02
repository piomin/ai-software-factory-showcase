import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'

import { router, documentTitleOf, setupUnauthorizedRedirect } from './router'
import routerSource from './router.ts?raw'
import { resetAuth, useAuth } from './composables/useAuth'
import { getProfile } from './api/auth'

// Resolved by Vite at transform time: empty means the deleted placeholder screen is gone from disk.
const bookingViewModules = import.meta.glob('./views/BookingView.vue')

const TOKEN_KEY = 'auth.token'

function mockUnauthorized(): void {
  vi.spyOn(globalThis, 'fetch').mockResolvedValue({
    ok: false,
    status: 401,
    json: async () => ({ title: 'Unauthorized', detail: 'Token expired', status: 401 }),
  } as Response)
}

function signOut(): void {
  sessionStorage.clear()
  resetAuth()
  setupUnauthorizedRedirect()
}

function signIn(): void {
  sessionStorage.clear()
  sessionStorage.setItem(TOKEN_KEY, 'jwt-signed-in')
  resetAuth()
  setupUnauthorizedRedirect()
}

describe('router auth guard', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    signOut()
    await router.replace('/')
  })

  it('lets a visitor reach public routes', async () => {
    await router.replace('/login')

    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.path).toBe('/login')
  })

  it('sends an unauthenticated visitor to /login with the redirect query set', async () => {
    await router.push('/my-reservations')

    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/my-reservations')
  })

  it('sends an unauthenticated visitor away from a reservation detail page', async () => {
    await router.push('/my-reservations/42')

    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/my-reservations/42')
  })

  it('allows an authenticated user through to a reservation detail page', async () => {
    signIn()

    await router.push('/my-reservations/42')

    expect(router.currentRoute.value.name).toBe('booking-details')
    expect(router.currentRoute.value.params.id).toBe('42')
  })

  it('sends an unauthenticated visitor away from the my-tickets page', async () => {
    await router.push('/my-reservations/42/tickets')

    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/my-reservations/42/tickets')
  })

  it('allows an authenticated user through to the my-tickets page', async () => {
    signIn()

    await router.push('/my-reservations/42/tickets')

    expect(router.currentRoute.value.name).toBe('my-tickets')
    expect(router.currentRoute.value.params.id).toBe('42')
  })

  it('keeps the full path (with query) as the redirect target', async () => {
    await router.push('/bookings/42?tab=tickets')

    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/my-reservations/42?tab=tickets')
  })

  it('redirects the legacy /bookings/:id path to the reservation screen (req 7.1)', async () => {
    signIn()

    await router.push('/bookings/42?tab=tickets')

    expect(router.currentRoute.value.name).toBe('booking-details')
    expect(router.currentRoute.value.path).toBe('/my-reservations/42')
    expect(router.currentRoute.value.params.id).toBe('42')
    expect(router.currentRoute.value.query.tab).toBe('tickets')
  })

  it('resolves the bare legacy /bookings/:id to the reservation screen (req 7.1)', async () => {
    signIn()

    await router.push('/bookings/42')

    expect(router.currentRoute.value.name).toBe('booking-details')
    expect(router.currentRoute.value.path).toBe('/my-reservations/42')
    expect(router.currentRoute.value.params.id).toBe('42')
  })

  it('no longer mounts the /bookings placeholder screen', () => {
    expect(router.getRoutes().some((route) => route.name === 'booking')).toBe(false)
    expect(routerSource).not.toContain('BookingView')
    expect(Object.keys(bookingViewModules)).toHaveLength(0)
  })

  it('lets a visitor read the public event page without logging in (5.1)', async () => {
    await router.push('/events/7')

    expect(router.currentRoute.value.name).toBe('event-detail')
    expect(router.currentRoute.value.params.eventId).toBe('7')
    expect(document.title).toBe('Event · Ticket Booking')
  })

  it('sends an unauthenticated visitor away from the seat map the event page links to (5.3)', async () => {
    await router.push('/events/7/seats')

    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/events/7/seats')
  })

  it('sends an unauthenticated visitor away from the booking page (6.5)', async () => {
    await router.push('/book/7')

    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/book/7')
  })

  it('allows an authenticated user through to the booking page', async () => {
    signIn()

    await router.push('/book/7')

    expect(router.currentRoute.value.path).toBe('/book/7')
  })

  it('allows an authenticated user through to a protected route', async () => {
    signIn()

    await router.push('/profile')

    expect(router.currentRoute.value.path).toBe('/profile')
  })

  it('sends an unauthenticated visitor away from the organizer area (7.5)', async () => {
    await router.push('/my-events')

    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/my-events')
  })

  it('allows a signed-in user through to the organizer area', async () => {
    signIn()

    await router.push('/my-events')

    expect(router.currentRoute.value.name).toBe('my-events')
  })

  it('sends an unauthenticated visitor away from the check-in screen', async () => {
    await router.push('/my-events/4/check-in')

    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/my-events/4/check-in')
  })

  it('allows a signed-in user through to the check-in screen with the event id', async () => {
    signIn()

    await router.push('/my-events/4/check-in')

    expect(router.currentRoute.value.name).toBe('event-check-in')
    expect(router.currentRoute.value.params.eventId).toBe('4')
  })

  it('returns a signed-in user on /login to the redirect target after login', async () => {
    signIn()

    await router.push('/login?redirect=/my-reservations')

    expect(router.currentRoute.value.path).toBe('/my-reservations')
  })

  it('ignores an unsafe (protocol-relative) redirect target', async () => {
    signIn()

    await router.push('/login?redirect=//evil.example.com')

    expect(router.currentRoute.value.path).toBe('/login')
  })

  it('redirects to login remembering the page when a call returns 401 (6.4)', async () => {
    signIn()
    await router.push('/profile')
    expect(router.currentRoute.value.path).toBe('/profile')

    mockUnauthorized()
    await expect(getProfile()).rejects.toThrow('Token expired')
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/profile')
    expect(useAuth().token.value).toBeNull()
  })
})

describe('document titles (req 2.4)', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    signOut()
    await router.replace('/')
  })

  it('titles the screen the user is on', async () => {
    expect(document.title).toBe('Events · Ticket Booking')

    await router.replace('/register')

    expect(document.title).toBe('Register · Ticket Booking')
  })

  it('titles a protected screen once the user is allowed in', async () => {
    signIn()

    await router.push('/profile')

    expect(document.title).toBe('Profile · Ticket Booking')
  })

  it('falls back to the plain app title when a route declares no title', () => {
    expect(documentTitleOf(undefined)).toBe('Ticket Booking')
    expect(documentTitleOf('')).toBe('Ticket Booking')
    expect(documentTitleOf('Tickets')).toBe('Tickets · Ticket Booking')
  })
})

describe('404 catch-all (req 2.5)', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    signOut()
    await router.replace('/')
  })

  it('routes an unknown path to the 404 screen and titles it', async () => {
    await router.push('/tickets/lost-and-found')

    expect(router.currentRoute.value.name).toBe('not-found')
    expect(router.currentRoute.value.meta.title).toBe('Page not found')
    expect(document.title).toBe('Page not found · Ticket Booking')
  })

  it('does not swallow a known path just because it is unknown to the visitor', async () => {
    await router.push('/login')

    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.name).not.toBe('not-found')
  })
})

describe('code splitting (N5)', () => {
  it('bundles only the home screen with the entry chunk', () => {
    const eager = routerSource
      .match(/^import\s+(\w+)\s+from\s+'\.\/(?:views|components)\/[^']+'/gmu)
      ?.map((line) => line.replace(/^import\s+(\w+)\s+from\s+'.*'$/u, '$1')) ?? []

    expect(eager).toEqual(['EventListView'])
    expect(routerSource).toContain("component: () => import('./views/ProfileView.vue')")
    expect(routerSource).toContain("component: () => import('./components/SeatMap.vue')")
    expect(routerSource).toContain("component: () => import('./views/NotFoundView.vue')")
    expect(routerSource).toContain("component: () => import('./views/EventDetailView.vue')")
  })
})
