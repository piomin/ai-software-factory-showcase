import { createRouter, createWebHistory, type NavigationGuard, type RouteRecordRaw } from 'vue-router'

import { setOnUnauthorized, useAuth } from './composables/useAuth'
import EventListView from './views/EventListView.vue'
import LoginView from './views/LoginView.vue'
import RegisterView from './views/RegisterView.vue'
import ProfileView from './views/ProfileView.vue'
import MyReservationsView from './views/MyReservationsView.vue'
import MyEventsView from './views/MyEventsView.vue'
import CheckInView from './views/CheckInView.vue'
import BookingDetails from './views/BookingDetails.vue'
import MyTicketsView from './views/MyTicketsView.vue'
import BookingView from './views/BookingView.vue'
import BookEventView from './views/BookEvent.vue'
import SeatMap from './components/SeatMap.vue'

declare module 'vue-router' {
  interface RouteMeta {
    /** When true the guard sends unauthenticated visitors to `/login?redirect=<target>`. */
    requiresAuth?: boolean
  }
}

const routes: RouteRecordRaw[] = [
  { path: '/', name: 'events', component: EventListView },
  { path: '/login', name: 'login', component: LoginView },
  { path: '/register', name: 'register', component: RegisterView },
  { path: '/profile', name: 'profile', component: ProfileView, meta: { requiresAuth: true } },
  { path: '/my-reservations', name: 'my-reservations', component: MyReservationsView, meta: { requiresAuth: true } },
  { path: '/my-events', name: 'my-events', component: MyEventsView, meta: { requiresAuth: true } },
  { path: '/my-events/:eventId/check-in', name: 'event-check-in', component: CheckInView, meta: { requiresAuth: true } },
  { path: '/my-reservations/:id', name: 'booking-details', component: BookingDetails, meta: { requiresAuth: true } },
  { path: '/my-reservations/:id/tickets', name: 'my-tickets', component: MyTicketsView, meta: { requiresAuth: true } },
  { path: '/bookings/:id', name: 'booking', component: BookingView, meta: { requiresAuth: true } },
  { path: '/book/:eventId', name: 'book', component: BookEventView, meta: { requiresAuth: true } },
  { path: '/events/:eventId/seats', name: 'seat-map', component: SeatMap, meta: { requiresAuth: true } },
]

export const LOGIN_PATH = '/login'

export const router = createRouter({
  history: createWebHistory(),
  routes,
})

/** Only same-origin absolute paths may be used as a post-login redirect target. */
function safeRedirect(redirect: unknown): string | null {
  if (typeof redirect !== 'string' || !redirect.startsWith('/') || redirect.startsWith('//')) {
    return null
  }
  return redirect
}

/**
 * Sends unauthenticated users to the login screen with the wanted target in `redirect` (6.2) and,
 * once signed in, returns them to that target instead of leaving them parked on the login form.
 */
export const authGuard: NavigationGuard = (to) => {
  const { isAuthenticated } = useAuth()
  if (to.meta.requiresAuth === true && !isAuthenticated.value) {
    return { path: LOGIN_PATH, query: { redirect: to.fullPath } }
  }
  if (to.name === 'login' && isAuthenticated.value) {
    const target = safeRedirect(to.query.redirect)
    if (target !== null) {
      return target
    }
  }
  return undefined
}

router.beforeEach(authGuard)

/**
 * Hooks the 401 handler from `useAuth` (6.4): when any call reveals an expired token the token is
 * already dropped, so bounce the user to the login screen remembering where they were. Re-entrant
 * calls from the login screen itself are ignored so the redirect never loops.
 */
export function setupUnauthorizedRedirect(): void {
  setOnUnauthorized(() => {
    const current = router.currentRoute.value
    if (current.name === 'login') {
      return
    }
    void router.replace({ path: LOGIN_PATH, query: { redirect: current.fullPath } })
  })
}

setupUnauthorizedRedirect()
