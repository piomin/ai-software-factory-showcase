import { computed, ref, type ComputedRef, type Ref } from 'vue'

import {
  getProfile as fetchProfile,
  login as requestLogin,
  logout as requestLogout,
  type AuthResult,
  type Profile,
} from '../api/auth'
import { registerAuthContext } from '../api/http'

/**
 * Client-side session state (req 2.1-2.4). The token is kept in module-level refs so every
 * component shares one session, and mirrored to sessionStorage so a page reload keeps the user
 * signed in. Neither the token nor any password is ever logged.
 */

const TOKEN_KEY = 'auth.token'
const PROFILE_KEY = 'auth.profile'

const token: Ref<string | null> = ref(readStoredToken())
const profile: Ref<Profile | null> = ref(readStoredProfile())

let unauthorizedHandler: (() => void) | null = null

const isAuthenticated: ComputedRef<boolean> = computed(() => token.value !== null && token.value !== '')

export function useAuth() {
  return {
    token,
    profile,
    isAuthenticated,
    login,
    logout,
    loadProfile,
    setOnUnauthorized,
  }
}

/** Signs in and keeps the returned token, so later calls send it as a Bearer token (2.1). */
export async function login(email: string, password: string): Promise<AuthResult> {
  const result = await requestLogin(email, password)
  storeToken(result.token)
  storeProfile(null)
  return result
}

/**
 * Discards the token (2.4): the server keeps no session, so clearing the stored token is what
 * logs the user out and guarantees the header is no longer sent. A failing call is ignored - the
 * local session is cleared either way, so a logout can never leave a stale token behind.
 */
export async function logout(): Promise<void> {
  try {
    await requestLogout()
  } catch {
    // Nothing to invalidate server-side; the token is dropped below regardless.
  } finally {
    storeToken(null)
    storeProfile(null)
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
  installAuthContext()
}

function handleUnauthorized(): void {
  storeToken(null)
  storeProfile(null)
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
    const parsed: unknown = JSON.parse(raw)
    if (typeof parsed !== 'object' || parsed === null) {
      return null
    }
    const candidate = parsed as Record<string, unknown>
    if (typeof candidate.email !== 'string' || typeof candidate.displayName !== 'string') {
      return null
    }
    return { email: candidate.email, displayName: candidate.displayName }
  } catch {
    return null
  }
}

function sessionStore(): Storage | null {
  try {
    return globalThis.sessionStorage ?? null
  } catch {
    return null
  }
}

installAuthContext()
