import { describe, it, expect, vi, beforeEach } from 'vitest'

import { resetAuth, useAuth } from './useAuth'
import { fetchBooking, type Booking } from '../api/bookings'
import { getProfile } from '../api/auth'
import type { AuthResult, Profile } from '../api/auth'

const TOKEN_KEY = 'auth.token'
const PROFILE_KEY = 'auth.profile'
const ROLE_KEY = 'auth.role'

const authResult: AuthResult = { token: 'jwt-signed-in', expiresInSeconds: 3600, displayName: 'Ada Lovelace' }
const organizerResult: AuthResult = { ...authResult, role: 'ORGANIZER' }
const customerResult: AuthResult = { ...authResult, role: 'CUSTOMER' }
const profile: Profile = { email: 'ada@example.com', displayName: 'Ada Lovelace' }
const booking: Booking = {
  id: 42,
  eventId: 7,
  customerName: 'Ada Lovelace',
  customerId: 7,
  tickets: 2,
  status: 'CONFIRMED',
  amount: 259.98,
  expiresAt: null,
}

function mockResponse(status: number, body: unknown, jsonFails = false): void {
  const json = async () => {
    if (jsonFails) {
      throw new SyntaxError('Unexpected end of JSON input')
    }
    return body
  }
  vi.spyOn(globalThis, 'fetch').mockResolvedValue({
    ok: status >= 200 && status < 300,
    status,
    json,
  } as Response)
}

function lastRequest(): { path: string; init: RequestInit } {
  const calls = vi.mocked(globalThis.fetch).mock.calls
  const [path, init] = calls[calls.length - 1]
  return { path: String(path), init: (init ?? {}) as RequestInit }
}

function authHeader(): string | null {
  return new Headers(lastRequest().init.headers).get('Authorization')
}

async function signIn(): Promise<void> {
  mockResponse(200, authResult)
  await useAuth().login('ada@example.com', 'secret1234')
}

describe('useAuth', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
  })

  it('starts signed out with no token and no profile', () => {
    const { token, profile: state, isAuthenticated } = useAuth()

    expect(token.value).toBeNull()
    expect(state.value).toBeNull()
    expect(isAuthenticated.value).toBe(false)
  })

  it('starts with no role and no organizer rights', () => {
    const { role, isOrganizer } = useAuth()

    expect(role.value).toBeNull()
    expect(isOrganizer.value).toBe(false)
  })

  it('restores the persisted token and profile from sessionStorage', () => {
    sessionStorage.setItem(TOKEN_KEY, 'jwt-restored')
    sessionStorage.setItem(PROFILE_KEY, JSON.stringify(profile))

    resetAuth()

    const { token, profile: state, isAuthenticated } = useAuth()
    expect(token.value).toBe('jwt-restored')
    expect(state.value).toEqual(profile)
    expect(isAuthenticated.value).toBe(true)
  })

  it('ignores a malformed persisted profile', () => {
    sessionStorage.setItem(PROFILE_KEY, '{"email": 42}')

    resetAuth()

    expect(useAuth().profile.value).toBeNull()
  })

  it('stores the ORGANIZER role from the login response and flips isOrganizer', async () => {
    mockResponse(200, organizerResult)

    await useAuth().login('ada@example.com', 'secret1234')

    expect(useAuth().role.value).toBe('ORGANIZER')
    expect(useAuth().isOrganizer.value).toBe(true)
    expect(sessionStorage.getItem(ROLE_KEY)).toBe('ORGANIZER')
  })

  it('keeps isOrganizer false for a customer login', async () => {
    mockResponse(200, customerResult)

    await useAuth().login('ada@example.com', 'secret1234')

    expect(useAuth().role.value).toBe('CUSTOMER')
    expect(useAuth().isOrganizer.value).toBe(false)
    expect(sessionStorage.getItem(ROLE_KEY)).toBe('CUSTOMER')
  })

  it('keeps isOrganizer false while the login response carries no role (#182)', async () => {
    mockResponse(200, authResult)

    await useAuth().login('ada@example.com', 'secret1234')

    expect(useAuth().role.value).toBeNull()
    expect(useAuth().isOrganizer.value).toBe(false)
    expect(sessionStorage.getItem(ROLE_KEY)).toBeNull()
  })

  it('drops an unknown role from the login response instead of trusting it', async () => {
    mockResponse(200, { ...authResult, role: 'SUPERUSER' })

    await useAuth().login('ada@example.com', 'secret1234')

    expect(useAuth().role.value).toBeNull()
    expect(useAuth().isOrganizer.value).toBe(false)
    expect(sessionStorage.getItem(ROLE_KEY)).toBeNull()
  })

  it('restores a persisted organizer role after a reload', () => {
    sessionStorage.setItem(TOKEN_KEY, 'jwt-restored')
    sessionStorage.setItem(ROLE_KEY, 'ORGANIZER')

    resetAuth()

    expect(useAuth().role.value).toBe('ORGANIZER')
    expect(useAuth().isOrganizer.value).toBe(true)
  })

  it('ignores a malformed persisted role', () => {
    sessionStorage.setItem(ROLE_KEY, 'root')

    resetAuth()

    expect(useAuth().role.value).toBeNull()
    expect(useAuth().isOrganizer.value).toBe(false)
  })

  it('stores the token on login and flips isAuthenticated', async () => {
    mockResponse(200, authResult)

    const result = await useAuth().login('ada@example.com', 'secret1234')

    expect(result).toEqual(authResult)
    expect(lastRequest().path).toBe('/api/accounts/login')
    expect(useAuth().token.value).toBe('jwt-signed-in')
    expect(sessionStorage.getItem(TOKEN_KEY)).toBe('jwt-signed-in')
    expect(useAuth().isAuthenticated.value).toBe(true)
  })

  it('drops a stale profile when a different user signs in', async () => {
    sessionStorage.setItem(PROFILE_KEY, JSON.stringify({ email: 'old@example.com', displayName: 'Old User' }))
    resetAuth()
    mockResponse(200, authResult)

    await useAuth().login('ada@example.com', 'secret1234')

    expect(useAuth().profile.value).toBeNull()
    expect(sessionStorage.getItem(PROFILE_KEY)).toBeNull()
  })

  it('drops the organizer rights of the previous session when a new user signs in', async () => {
    mockResponse(200, organizerResult)
    await useAuth().login('organizer@example.com', 'secret1234')
    expect(useAuth().isOrganizer.value).toBe(true)

    mockResponse(200, customerResult)
    await useAuth().login('ada@example.com', 'secret1234')

    expect(useAuth().role.value).toBe('CUSTOMER')
    expect(useAuth().isOrganizer.value).toBe(false)

    mockResponse(200, authResult)
    await useAuth().login('someone@example.com', 'secret1234')

    expect(useAuth().role.value).toBeNull()
    expect(useAuth().isOrganizer.value).toBe(false)
    expect(sessionStorage.getItem(ROLE_KEY)).toBeNull()
  })

  it('discards the token on logout so it is no longer sent (2.4)', async () => {
    await signIn()
    mockResponse(200, profile)
    await useAuth().loadProfile()
    expect(useAuth().profile.value).toEqual(profile)

    vi.mocked(globalThis.fetch).mockClear()
    mockResponse(204, null, true)
    await useAuth().logout()

    expect(lastRequest().path).toBe('/api/accounts/logout')
    expect(authHeader()).toBe('Bearer jwt-signed-in')
    expect(useAuth().token.value).toBeNull()
    expect(useAuth().profile.value).toBeNull()
    expect(useAuth().isAuthenticated.value).toBe(false)
    expect(sessionStorage.getItem(TOKEN_KEY)).toBeNull()
    expect(sessionStorage.getItem(PROFILE_KEY)).toBeNull()

    vi.mocked(globalThis.fetch).mockClear()
    mockResponse(200, profile)
    await getProfile()

    expect(vi.mocked(globalThis.fetch).mock.calls).toHaveLength(1)
    expect(authHeader()).toBeNull()
  })

  it('clears the session even when the logout call fails', async () => {
    await signIn()

    mockResponse(503, { title: 'Service Unavailable', detail: 'account-service is down', status: 503 })
    await useAuth().logout()

    expect(useAuth().token.value).toBeNull()
    expect(useAuth().isAuthenticated.value).toBe(false)
    expect(sessionStorage.getItem(TOKEN_KEY)).toBeNull()
  })

  it('drops the organizer role on logout so the rights go with the token', async () => {
    mockResponse(200, organizerResult)
    await useAuth().login('ada@example.com', 'secret1234')
    expect(useAuth().isOrganizer.value).toBe(true)

    mockResponse(204, null, true)
    await useAuth().logout()

    expect(useAuth().role.value).toBeNull()
    expect(useAuth().isOrganizer.value).toBe(false)
    expect(sessionStorage.getItem(ROLE_KEY)).toBeNull()
  })

  it('drops the organizer role when a call answers 401', async () => {
    mockResponse(200, organizerResult)
    await useAuth().login('ada@example.com', 'secret1234')

    mockResponse(401, { title: 'Unauthorized', detail: 'Token expired', status: 401 })
    await expect(fetchBooking(42)).rejects.toThrow('Token expired')

    expect(useAuth().role.value).toBeNull()
    expect(useAuth().isOrganizer.value).toBe(false)
    expect(sessionStorage.getItem(ROLE_KEY)).toBeNull()
  })

  it('removes every persisted seat selection on logout but leaves other keys alone (5.2)', async () => {
    await signIn()
    sessionStorage.setItem('seat-selection:7', '[101,102]')
    sessionStorage.setItem('seat-selection:9', '[103]')
    sessionStorage.setItem('some.other.key', 'keep-me')

    mockResponse(204, null, true)
    await useAuth().logout()

    expect(sessionStorage.getItem('seat-selection:7')).toBeNull()
    expect(sessionStorage.getItem('seat-selection:9')).toBeNull()
    expect(sessionStorage.getItem('some.other.key')).toBe('keep-me')
    expect(sessionStorage.getItem(TOKEN_KEY)).toBeNull()
  })

  it('keeps the persisted seat selection when a call answers 401, so it survives the re-login round-trip', async () => {
    await signIn()
    sessionStorage.setItem('seat-selection:7', '[101,102]')

    mockResponse(401, { title: 'Unauthorized', detail: 'Token expired', status: 401 })
    await expect(fetchBooking(42)).rejects.toThrow('Token expired')

    expect(sessionStorage.getItem('seat-selection:7')).toBe('[101,102]')
    expect(sessionStorage.getItem(TOKEN_KEY)).toBeNull()
  })

  it('loads and persists the profile', async () => {
    await signIn()
    mockResponse(200, profile)

    const loaded = await useAuth().loadProfile()

    expect(loaded).toEqual(profile)
    expect(lastRequest().path).toBe('/api/accounts/me')
    expect(authHeader()).toBe('Bearer jwt-signed-in')
    expect(sessionStorage.getItem(PROFILE_KEY)).toBe(JSON.stringify(profile))
  })

  it('does not call the account service when loading a profile while signed out', async () => {
    const loaded = await useAuth().loadProfile()

    expect(loaded).toBeNull()
    expect(vi.mocked(globalThis.fetch)).not.toHaveBeenCalled()
  })

  it('publishes a profile pushed by a view into the state and sessionStorage', () => {
    const renamed: Profile = { email: 'ada@example.com', displayName: 'Ada L.' }

    useAuth().setProfile(renamed)

    expect(useAuth().profile.value).toEqual(renamed)
    expect(sessionStorage.getItem(PROFILE_KEY)).toBe(JSON.stringify(renamed))
  })

  it('ignores a malformed profile instead of corrupting the session', () => {
    useAuth().setProfile(profile)

    useAuth().setProfile({ email: 42, displayName: 'Ada L.' } as unknown as Profile)
    useAuth().setProfile('not-a-profile' as unknown as Profile)

    expect(useAuth().profile.value).toEqual(profile)
    expect(sessionStorage.getItem(PROFILE_KEY)).toBe(JSON.stringify(profile))
  })

  it('forgets the profile when setProfile is called with null', () => {
    useAuth().setProfile(profile)

    useAuth().setProfile(null)

    expect(useAuth().profile.value).toBeNull()
    expect(sessionStorage.getItem(PROFILE_KEY)).toBeNull()
  })

  it('clears the token and notifies when any call answers 401', async () => {
    const onUnauthorized = vi.fn()
    useAuth().setOnUnauthorized(onUnauthorized)
    await signIn()

    mockResponse(401, { title: 'Unauthorized', detail: 'Token expired', status: 401 })
    await expect(fetchBooking(42)).rejects.toThrow('Token expired')

    expect(onUnauthorized).toHaveBeenCalledTimes(1)
    expect(useAuth().token.value).toBeNull()
    expect(useAuth().profile.value).toBeNull()
    expect(useAuth().isAuthenticated.value).toBe(false)
    expect(sessionStorage.getItem(TOKEN_KEY)).toBeNull()
  })

  it('surfaces the availability message when a profile call fails', async () => {
    await signIn()
    mockResponse(500, { title: 'Internal Server Error', detail: 'account-service is down', status: 500 })

    await expect(useAuth().loadProfile()).rejects.toThrow('Accounts are temporarily unavailable')
    expect(useAuth().profile.value).toBeNull()
  })
})
