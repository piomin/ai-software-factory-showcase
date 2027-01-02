import { createRouter, createWebHistory, type NavigationGuard, type RouteRecordRaw } from 'vue-router'

import { setOnUnauthorized, useAuth } from './composables/useAuth'
import { safeRedirect } from './utils/redirect'
// Only the home screen is bundled with the first page; every other screen is code-split so the
// entry chunk stays small (N5 of #260), and lazy imports are also what keeps a cold start on a
// slow connection down to the one screen the user asked for.
import EventListView from './views/EventListView.vue'

declare module 'vue-router' {
  interface RouteMeta {
    /** When true the guard sends unauthenticated visitors to `/login?redirect=<target>`. */
    requiresAuth?: boolean
    /** Text of the browser tab title, rendered as `<title> · Ticket Booking` by the afterEach hook. */
    title?: string
    /**
     * Content column the app shell gives the screen: `wide` for lists, seat maps and organizer
     * tables, `narrow` for forms and single-record panels. Defaults to `wide` when unset.
     */
    layout?: 'wide' | 'narrow'
  }
}

const routes: RouteRecordRaw[] = [
  { path: '/', name: 'events', component: EventListView, meta: { title: 'Events', layout: 'wide' } },
  { path: '/login', name: 'login', component: () => import('./views/LoginView.vue'), meta: { title: 'Log in', layout: 'wide' } },
  { path: '/register', name: 'register', component: () => import('./views/RegisterView.vue'), meta: { title: 'Register', layout: 'wide' } },
  {
    path: '/profile',
    name: 'profile',
    component: () => import('./views/ProfileView.vue'),
    meta: { requiresAuth: true, title: 'Profile', layout: 'narrow' },
  },
  {
    path: '/my-reservations',
    name: 'my-reservations',
    component: () => import('./views/MyReservationsView.vue'),
    meta: { requiresAuth: true, title: 'My reservations', layout: 'wide' },
  },
  {
    path: '/my-events',
    name: 'my-events',
    component: () => import('./views/MyEventsView.vue'),
    meta: { requiresAuth: true, title: 'My events', layout: 'wide' },
  },
  {
    path: '/my-events/:eventId/check-in',
    name: 'event-check-in',
    component: () => import('./views/CheckInView.vue'),
    meta: { requiresAuth: true, title: 'Ticket check-in', layout: 'wide' },
  },
  {
    path: '/my-reservations/:id',
    name: 'booking-details',
    component: () => import('./views/BookingDetails.vue'),
    meta: { requiresAuth: true, title: 'Reservation', layout: 'narrow' },
  },
  {
    path: '/my-reservations/:id/tickets',
    name: 'my-tickets',
    component: () => import('./views/MyTicketsView.vue'),
    meta: { requiresAuth: true, title: 'Tickets', layout: 'narrow' },
  },
  // Legacy deep link (N7 of #260, req 7.1): old messages and bookmarks point at `/bookings/:id`,
  // which only ever showed a placeholder. It now lands on the real reservation screen; the query
  // and hash travel along, and auth is enforced by the target route's own guard.
  {
    path: '/bookings/:id',
    redirect: (to) => ({
      path: '/my-reservations/' + to.params.id,
      query: to.query,
      hash: to.hash,
    }),
  },
  {
    path: '/book/:eventId',
    name: 'book',
    component: () => import('./views/BookEvent.vue'),
    meta: { requiresAuth: true, title: 'Book without choosing seats', layout: 'narrow' },
  },
  // Public event page (req 5 of #260): the parent of the seat map, open to visitors; its booking
  // CTAs point at the auth-guarded routes below, so login is only demanded at booking start (5.3).
  {
    path: '/events/:eventId',
    name: 'event-detail',
    component: () => import('./views/EventDetailView.vue'),
    meta: { title: 'Event', layout: 'narrow' },
  },
  {
    path: '/events/:eventId/seats',
    name: 'seat-map',
    component: () => import('./components/SeatMap.vue'),
    meta: { requiresAuth: true, title: 'Choose seats', layout: 'wide' },
  },
  // Catch-all (req 2.5 of #260): any path the app does not know renders the designed 404 screen
  // instead of an empty page; it is public so a lost visitor can always get back to the events.
  {
    path: '/:pathMatch(.*)*',
    name: 'not-found',
    component: () => import('./views/NotFoundView.vue'),
    meta: { title: 'Page not found', layout: 'narrow' },
  },
]

export const LOGIN_PATH = '/login'

export const APP_TITLE = 'Ticket Booking'

/** Tab title for a route: `Screen · Ticket Booking`, and the bare app title when a route has none. */
export function documentTitleOf(routeTitle: string | undefined): string {
  return routeTitle === undefined || routeTitle === '' ? APP_TITLE : `${routeTitle} · ${APP_TITLE}`
}

export const router = createRouter({
  history: createWebHistory(),
  routes,
})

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

/** Gives every screen its own document title (req 2.4 of #260), including the 404 screen. */
router.afterEach((to) => {
  document.title = documentTitleOf(to.meta.title)
})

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
