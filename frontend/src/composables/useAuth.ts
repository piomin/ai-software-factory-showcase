import { computed, ref, type ComputedRef, type Ref } from 'vue'

import {
  getProfile as fetchProfile,
  login as requestLogin,
  logout as requestLogout,
  type AuthResult,
  type Profile,
  type UserRole,
} from '../api/auth'
import { registerAuthContext } from '../api/http'
import { clearSeatSelections } from './useSeatMap'

/**
 * Client-side session state (req 2.1-2.4). The token is kept in module-level refs so every
 * component shares one session, and mirrored to sessionStorage so a page reload keeps the user
 * signed in. Neither the token nor any password is ever logged.
 */

const TOKEN_KEY = 'auth.token'
const PROFILE_KEY = 'auth.profile'
const ROLE_KEY = 'auth.role'

const token: Ref<string | null> = ref(readStoredToken())
const profile: Ref<Profile | null> = ref(readStoredProfile())
const role: Ref<UserRole | null> = ref(readStoredRole())

let unauthorizedHandler: (() => void) | null = null

const isAuthenticated: ComputedRef<boolean> = computed(() => token.value !== null && token.value !== '')

/**
 * Role of the signed-in user, taken from the login response (#182) rather than decoded from the
 * JWT, so no token-parsing dependency is needed. `null` while signed out and for accounts whose
 * login response carries no role yet.
 */
const isOrganizer: ComputedRef<boolean> = computed(() => role.value === 'ORGANIZER')

export function useAuth() {
  return {
    token,
    profile,
    role,
    isAuthenticated,
    isOrganizer,
    login,
    logout,
    loadProfile,
    setProfile,
    setOnUnauthorized,
  }
}

/** Signs in and keeps the returned token, so later calls send it as a Bearer token (2.1). */
export async function login(email: string, password: string): Promise<AuthResult> {
  const result = await requestLogin(email, password)
  storeToken(result.token)
  storeProfile(null)
  storeRole(asRole(result.role))
  return result
}

/**
 * Discards the token (2.4): the server keeps no session, so clearing the stored token is what
 * logs the user out and guarantees the header is no longer sent. A failing call is ignored - the
 * local session is cleared either way, so a logout can never leave a stale token behind. Every
 * persisted seat selection goes with the session (5.2); a 401 instead keeps them, so the
 * selection survives the re-login round-trip an expired token forces (5.1).
 */
export async function logout(): Promise<void> {
  try {
    await requestLogout()
  } catch {
    // Nothing to invalidate server-side; the token is dropped below regardless.
  } finally {
    storeToken(null)
    storeProfile(null)
    storeRole(null)
    clearSeatSelections()
  }
}

/** Loads the profile of the signed-in customer; without a token no call is made. */
export async function loadProfile(): Promise<Profile | null> {
  if (token.value === null) {
    storeProfile(null)
    return null
  }
  const loaded = await fetchProfile()
  storeProfile(loaded)
  return loaded
}

/**
 * Publishes a profile that a call already returned (e.g. the response of a display-name change,
 * req 6.2) into the shared session state, so the header shows it without another round-trip.
 * Anything that is not a valid profile - or `null` to forget it - keeps the session consistent:
 * invalid input is ignored instead of corrupting what is stored.
 */
export function setProfile(next: Profile | null): void {
  if (next === null) {
    storeProfile(null)
    return
  }
  const valid = asProfile(next)
  if (valid === null) {
    return
  }
  storeProfile(valid)
}

/**
 * Hook for the app (6.4): called whenever any call comes back 401, after the token has been
 * dropped - use it to show the sign-in form. Pass `null` to remove the handler.
 */
export function setOnUnauthorized(handler: (() => void) | null): void {
  unauthorizedHandler = handler
}

/**
 * Test helper: re-reads the persisted session from sessionStorage and clears the registered
 * unauthorized handler, so module state does not leak between tests. Clear sessionStorage first
 * for a clean slate.
 */
export function resetAuth(): void {
  unauthorizedHandler = null
  token.value = readStoredToken()
  profile.value = readStoredProfile()
  role.value = readStoredRole()
  installAuthContext()
}

function handleUnauthorized(): void {
  storeToken(null)
  storeProfile(null)
  storeRole(null)
  unauthorizedHandler?.()
}

function installAuthContext(): void {
  registerAuthContext({ getToken: () => token.value, onUnauthorized: handleUnauthorized })
}

function storeToken(next: string | null): void {
  token.value = next
  const store = sessionStore()
  if (store === null) {
    return
  }
  try {
    if (next === null) {
      store.removeItem(TOKEN_KEY)
    } else {
      store.setItem(TOKEN_KEY, next)
    }
  } catch {
    // Storage can refuse writes (private mode); the in-memory session still works.
  }
}

function storeProfile(next: Profile | null): void {
  profile.value = next
  const store = sessionStore()
  if (store === null) {
    return
  }
  try {
    if (next === null) {
      store.removeItem(PROFILE_KEY)
    } else {
      store.setItem(PROFILE_KEY, JSON.stringify(next))
    }
  } catch {
    // Same reason as for the token.
  }
}

function readStoredToken(): string | null {
  try {
    return sessionStore()?.getItem(TOKEN_KEY) ?? null
  } catch {
    return null
  }
}

function storeRole(next: UserRole | null): void {
  role.value = next
  const store = sessionStore()
  if (store === null) {
    return
  }
  try {
    if (next === null) {
      store.removeItem(ROLE_KEY)
    } else {
      store.setItem(ROLE_KEY, next)
    }
  } catch {
    // Same reason as for the token.
  }
}

function readStoredRole(): UserRole | null {
  let raw: string | null = null
  try {
    raw = sessionStore()?.getItem(ROLE_KEY) ?? null
  } catch {
    return null
  }
  return asRole(raw)
}

/** Narrows an unknown login value to a known role, dropping `null` and unknown roles. */
function asRole(candidate: unknown): UserRole | null {
  return candidate === 'ORGANIZER' || candidate === 'CUSTOMER' ? candidate : null
}

function readStoredProfile(): Profile | null {
  let raw: string | null = null
  try {
    raw = sessionStore()?.getItem(PROFILE_KEY) ?? null
  } catch {
    return null
  }
  if (raw === null) {
    return null
  }
  try {
    return asProfile(JSON.parse(raw) as unknown)
  } catch {
    return null
  }
}

/** Narrows an unknown value to a profile, returning `null` when it does not look like one. */
function asProfile(candidate: unknown): Profile | null {
  if (typeof candidate !== 'object' || candidate === null) {
    return null
  }
  const fields = candidate as Record<string, unknown>
  if (typeof fields.email !== 'string' || typeof fields.displayName !== 'string') {
    return null
  }
  return { email: fields.email, displayName: fields.displayName }
}

function sessionStore(): Storage | null {
  try {
    return globalThis.sessionStorage ?? null
  } catch {
    return null
  }
}

installAuthContext()
