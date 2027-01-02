<script setup lang="ts">
/**
 * Shell header (req 2.2/2.3 of #260): wordmark back to the events, primary navigation that marks
 * the current route, and an account menu carrying the profile link and the sign-out.
 *
 * Permissions are unchanged from #97/#98/#103 (N1): the organizer area link is rendered only while
 * `useAuth().isOrganizer` holds, never from a route the customer could type in. Both menus are
 * plain buttons with `aria-expanded` so they work with the keyboard alone, Escape closes them and
 * focus lands back on the control, and any navigation closes the mobile menu (2.3).
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import BaseIcon from './ui/BaseIcon.vue'
import { useAuth } from '../composables/useAuth'

const { isAuthenticated, isOrganizer, profile, logout } = useAuth()
const route = useRoute()
const router = useRouter()

const navOpen = ref(false)
const menuOpen = ref(false)

const navToggle = ref<HTMLButtonElement | null>(null)
const accountToggle = ref<HTMLButtonElement | null>(null)
const account = ref<HTMLDivElement | null>(null)

const displayName = computed(() => profile.value?.displayName ?? 'Account')

/** Current-route marking: exact for the events link, prefix for the areas a detail page belongs to. */
function isCurrent(path: string): boolean {
  if (path === '/') {
    return route.path === '/'
  }
  return route.path === path || route.path.startsWith(`${path}/`)
}

function toggleNav(): void {
  navOpen.value = !navOpen.value
  if (!navOpen.value) {
    navToggle.value?.focus()
  }
}

function closeNav(): void {
  navOpen.value = false
}

function toggleMenu(): void {
  menuOpen.value = !menuOpen.value
  if (!menuOpen.value) {
    accountToggle.value?.focus()
  }
}

function closeMenu(): void {
  menuOpen.value = false
}

/** Escape closes whichever menu is open and returns the focus to its control (2.3). */
function onHeaderEscape(): void {
  if (menuOpen.value) {
    menuOpen.value = false
    accountToggle.value?.focus()
    return
  }
  if (navOpen.value) {
    navOpen.value = false
    navToggle.value?.focus()
  }
}

async function onLogout(): Promise<void> {
  closeMenu()
  closeNav()
  await logout()
  await router.push('/')
}

// A navigation is the end of a menu's job: close both so the next screen starts uncluttered.
watch(
  () => route.fullPath,
  () => {
    navOpen.value = false
    menuOpen.value = false
  },
)

// Clicking anywhere outside the account menu dismisses it; the trigger itself is inside the
// container, so its own click keeps toggling instead of closing and reopening.
function onDocumentPointerDown(event: PointerEvent): void {
  const target = event.target as Node | null
  if (target === null || account.value === null) {
    return
  }
  if (!account.value.contains(target)) {
    menuOpen.value = false
  }
}

watch(menuOpen, (open) => {
  if (open) {
    document.addEventListener('pointerdown', onDocumentPointerDown)
  } else {
    document.removeEventListener('pointerdown', onDocumentPointerDown)
  }
})

onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocumentPointerDown)
})
</script>

<template>
  <header class="app-header" @keydown.esc="onHeaderEscape">
    <RouterLink class="wordmark" to="/" @click="closeNav()">
      <BaseIcon class="wordmark-icon" name="ticket" :size="22" />
      <span class="wordmark-text">Ticket Booking</span>
    </RouterLink>

    <button
      ref="navToggle"
      class="nav-toggle"
      type="button"
      :aria-expanded="navOpen ? 'true' : 'false'"
      aria-controls="primary-nav"
      @click="toggleNav"
    >
      <span>{{ navOpen ? 'Close' : 'Menu' }}</span>
      <BaseIcon :name="navOpen ? 'close' : 'chevron-right'" :size="18" />
    </button>

    <nav id="primary-nav" class="primary-nav" :class="{ 'is-open': navOpen }">
      <ul class="nav-list">
        <li>
          <RouterLink
            class="nav-link nav-events"
            to="/"
            :class="{ 'is-current': isCurrent('/') }"
            :aria-current="isCurrent('/') ? 'page' : undefined"
          >Events</RouterLink>
        </li>
        <li v-if="isAuthenticated">
          <RouterLink
            class="nav-link my-reservations"
            to="/my-reservations"
            :class="{ 'is-current': isCurrent('/my-reservations') }"
            :aria-current="isCurrent('/my-reservations') ? 'page' : undefined"
          >My reservations</RouterLink>
        </li>
        <li v-if="isOrganizer">
          <RouterLink
            class="nav-link my-events"
            to="/my-events"
            :class="{ 'is-current': isCurrent('/my-events') }"
            :aria-current="isCurrent('/my-events') ? 'page' : undefined"
          >My events</RouterLink>
        </li>
      </ul>
    </nav>

    <div v-if="isAuthenticated" ref="account" class="account">
      <button
        ref="accountToggle"
        class="account-toggle"
        type="button"
        :aria-expanded="menuOpen ? 'true' : 'false'"
        aria-controls="account-menu"
        @click="toggleMenu"
      >
        <BaseIcon name="user" :size="18" />
        <span class="display-name">{{ displayName }}</span>
        <BaseIcon class="account-caret" :class="{ 'is-open': menuOpen }" name="chevron-down" :size="16" />
      </button>

      <ul v-show="menuOpen" id="account-menu" class="account-menu">
        <li v-if="profile !== null" class="account-email">{{ profile.email }}</li>
        <li>
          <RouterLink class="account-item profile" to="/profile" @click="closeMenu">Profile</RouterLink>
        </li>
        <li>
          <button class="account-item logout" type="button" @click="onLogout">Log out</button>
        </li>
      </ul>
    </div>
    <RouterLink v-else class="login" to="/login" @click="closeNav()">Log in</RouterLink>
  </header>
</template>

<style scoped>
.app-header {
  align-items: center;
  background-color: var(--color-surface);
  border-bottom: 1px solid var(--color-border-control);
  box-shadow: var(--shadow-sm);
  display: flex;
  gap: var(--space-m);
  padding: var(--space-s) var(--space-m);
  position: sticky;
  top: 0;
  z-index: 20;
}

.wordmark {
  align-items: center;
  color: var(--color-text);
  display: inline-flex;
  font-family: var(--font-heading);
  font-size: 1.125rem;
  font-weight: 700;
  gap: var(--space-2xs);
  text-decoration: none;
  white-space: nowrap;
}

.wordmark-icon {
  color: var(--color-accent);
}

.wordmark:focus-visible,
.nav-link:focus-visible,
.login:focus-visible,
.nav-toggle:focus-visible,
.account-toggle:focus-visible,
.account-item:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.nav-toggle {
  align-items: center;
  background-color: var(--color-surface-raised);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-s);
  color: var(--color-text);
  cursor: pointer;
  display: none;
  font-family: var(--font-body);
  gap: var(--space-2xs);
  margin-inline-start: auto;
  padding: var(--space-2xs) var(--space-s);
}

.primary-nav {
  display: flex;
  margin-inline-start: auto;
}

.nav-list {
  align-items: center;
  display: flex;
  gap: var(--space-xs);
  list-style: none;
  margin: 0;
  padding: 0;
}

.nav-link {
  border-radius: var(--radius-s);
  color: var(--color-text-muted);
  display: inline-block;
  padding: var(--space-2xs) var(--space-xs);
  text-decoration: none;
  transition: color var(--motion-fast) var(--easing-standard);
}

.nav-link:hover {
  color: var(--color-text);
}

/* The current screen is marked by colour *and* an underline, never by colour alone. */
.nav-link.is-current {
  border-bottom: 2px solid var(--color-accent);
  color: var(--color-text);
  font-weight: 600;
}

.account {
  min-width: 0;
  position: relative;
}

.account-toggle {
  align-items: center;
  background-color: var(--color-surface-raised);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-full);
  color: var(--color-text);
  cursor: pointer;
  display: inline-flex;
  font-family: var(--font-body);
  gap: var(--space-2xs);
  max-width: 100%;
  padding: var(--space-2xs) var(--space-s);
  transition: border-color var(--motion-fast) var(--easing-standard);
}

.account-toggle:hover {
  border-color: var(--color-accent);
}

.display-name {
  font-weight: 600;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.account-caret {
  transition: transform var(--motion-fast) var(--easing-standard);
}

.account-caret.is-open {
  transform: rotate(180deg);
}

.account-menu {
  background-color: var(--color-surface-raised);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-m);
  box-shadow: var(--shadow-lg);
  display: grid;
  gap: var(--space-3xs);
  list-style: none;
  margin: 0;
  max-width: 90vw;
  min-width: 13rem;
  padding: var(--space-2xs);
  position: absolute;
  right: 0;
  top: calc(100% + var(--space-2xs));
  width: max-content;
  z-index: 30;
}

.account-email {
  color: var(--color-text-muted);
  overflow: hidden;
  padding: var(--space-2xs) var(--space-xs);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.account-item {
  background-color: transparent;
  border: 0;
  border-radius: var(--radius-s);
  color: var(--color-text);
  cursor: pointer;
  display: block;
  font-family: var(--font-body);
  font-size: 1rem;
  padding: var(--space-2xs) var(--space-xs);
  text-align: start;
  text-decoration: none;
  width: 100%;
}

.account-item:hover {
  background-color: var(--color-surface);
}

button.account-item.logout {
  color: var(--color-danger);
}

.login {
  background-color: var(--color-accent);
  border-radius: var(--radius-s);
  color: var(--color-background);
  margin-inline-start: auto;
  padding: var(--space-2xs) var(--space-s);
  text-decoration: none;
  white-space: nowrap;
}

/* Mobile (2.3): the navigation folds behind a Menu button and the account menu takes the space the
   links had; the panel is a normal list, so Tab reaches every link and Escape closes it. */
@media (max-width: 48rem) {
  .app-header {
    flex-wrap: wrap;
    gap: var(--space-xs);
  }

  .nav-toggle {
    display: inline-flex;
  }

  .login {
    margin-inline-start: 0;
  }

  .primary-nav {
    background-color: var(--color-surface);
    border-bottom: 1px solid var(--color-border-control);
    display: none;
    left: 0;
    padding: var(--space-xs) var(--space-m) var(--space-s);
    position: absolute;
    right: 0;
    top: 100%;
    width: auto;
  }

  .primary-nav.is-open {
    display: block;
  }

  .nav-list {
    align-items: start;
    flex-direction: column;
    gap: var(--space-2xs);
  }

  .nav-link {
    display: block;
    padding: var(--space-xs) 0;
    width: 100%;
  }
}
</style>
