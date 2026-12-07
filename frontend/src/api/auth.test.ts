import { describe, it, expect, vi, beforeEach } from 'vitest'

import {
  ApiError,
  UNAVAILABLE_MESSAGE,
  changePassword,
  getProfile,
  login,
  logout,
  register,
  updateDisplayName,
  type Account,
  type AuthResult,
  type Profile,
} from './auth'
import { resetAuth, useAuth } from '../composables/useAuth'

const token = 'jwt-abc.123'

const authResult: AuthResult = { token, expiresInSeconds: 3600, displayName: 'Ada Lovelace' }
const profile: Profile = { email: 'ada@example.com', displayName: 'Ada Lovelace' }
const account: Account = { id: 7, email: 'ada@example.com', displayName: 'Ada Lovelace' }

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

function mockNoContent(status = 204): void {
  mockResponse(status, null, true)
}

async function expectRejection(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise
  } catch (reason: unknown) {
    return reason as ApiError
  }
  throw new Error('Expected the call to reject')
}

function requests(): { path: string; init: RequestInit }[] {
  return vi.mocked(globalThis.fetch).mock.calls.map(([path, init]) => ({
    path: String(path),
    init: (init ?? {}) as RequestInit,
  }))
}

function lastRequest(): { path: string; init: RequestInit } {
  const all = requests()
  return all[all.length - 1]
}

function authHeader(index = -1): string | null {
  const all = requests()
  const init = index < 0 ? all[all.length + index]?.init : all[index]?.init
  return new Headers(init?.headers).get('Authorization')
}

async function signIn(): Promise<void> {
  mockResponse(200, authResult)
  await useAuth().login('ada@example.com', 'correct horse battery')
  vi.mocked(globalThis.fetch).mockClear()
}

describe('auth api client', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    resetAuth()
  })

  describe('register', () => {
    it('posts the registration payload and returns the created account', async () => {
      mockResponse(201, account)

      const result = await register({ email: 'ada@example.com', displayName: 'Ada Lovelace', password: 'secret1234' })

      expect(result).toEqual(account)
      const { path, init } = lastRequest()
      expect(path).toBe('/api/accounts/register')
      expect(init.method).toBe('POST')
      expect(init.headers).toEqual({ 'Content-Type': 'application/json' })
      expect(init.body).toBe(JSON.stringify({ email: 'ada@example.com', displayName: 'Ada Lovelace', password: 'secret1234' }))
    })
  })

  describe('login', () => {
    it('posts the credentials and returns the token', async () => {
      mockResponse(200, authResult)

      const result = await login('ada@example.com', 'secret1234')

      expect(result).toEqual(authResult)
      const { path, init } = lastRequest()
      expect(path).toBe('/api/accounts/login')
      expect(init.method).toBe('POST')
      expect(init.body).toBe(JSON.stringify({ email: 'ada@example.com', password: 'secret1234' }))
      expect(authHeader()).toBeNull()
    })

    it('returns the role the login response carries (#182)', async () => {
      mockResponse(200, { ...authResult, role: 'ORGANIZER' })

      const result = await login('ada@example.com', 'secret1234')

      expect(result.role).toBe('ORGANIZER')
    })

    it('leaves the role absent when the response has none', async () => {
      mockResponse(200, authResult)

      const result = await login('ada@example.com', 'secret1234')

      expect(result.role).toBeUndefined()
    })
  })

  describe('getProfile', () => {
    it('omits the Authorization header while signed out', async () => {
      mockResponse(200, profile)

      await expect(getProfile()).resolves.toEqual(profile)

      const { path, init } = lastRequest()
      expect(path).toBe('/api/accounts/me')
      expect(init.method).toBeUndefined()
      expect(authHeader()).toBeNull()
    })

    it('sends the Bearer token once a token exists and omits it again after logout', async () => {
      await signIn()
      mockResponse(200, profile)

      await getProfile()

      expect(lastRequest().path).toBe('/api/accounts/me')
      expect(authHeader()).toBe(`Bearer ${token}`)

      vi.mocked(globalThis.fetch).mockClear()
      mockNoContent()
      await useAuth().logout()

      const logoutCall = requests()[0]
      expect(logoutCall.path).toBe('/api/accounts/logout')
      expect(new Headers(logoutCall.init.headers).get('Authorization')).toBe(`Bearer ${token}`)

      mockResponse(200, profile)
      await getProfile()

      expect(authHeader()).toBeNull()
    })

    it('updates the display name and returns the new profile', async () => {
      await signIn()
      mockResponse(200, { ...profile, displayName: 'Ada L.' })

      const result = await updateDisplayName('Ada L.')

      expect(result).toEqual({ ...profile, displayName: 'Ada L.' })
      const { path, init } = lastRequest()
      expect(path).toBe('/api/accounts/me')
      expect(init.method).toBe('PATCH')
      expect(init.body).toBe(JSON.stringify({ displayName: 'Ada L.' }))
      expect(authHeader()).toBe(`Bearer ${token}`)
    })
  })

  describe('changePassword', () => {
    it('resolves on the 204 response without parsing a body', async () => {
      await signIn()
      mockNoContent()

      await expect(changePassword('secret1234', 'secret5678')).resolves.toBeUndefined()

      const { path, init } = lastRequest()
      expect(path).toBe('/api/accounts/me/password')
      expect(init.method).toBe('PUT')
      expect(init.body).toBe(JSON.stringify({ currentPassword: 'secret1234', newPassword: 'secret5678' }))
    })

    it('surfaces the server detail when the current password does not match', async () => {
      await signIn()
      mockResponse(403, { title: 'Forbidden', detail: 'Current password is not correct', status: 403 })

      const error = await expectRejection(changePassword('wrong', 'secret5678'))

      expect(error).toBeInstanceOf(ApiError)
      expect(error.message).toBe('Current password is not correct')
      expect(error.status).toBe(403)
    })
  })

  describe('logout', () => {
    it('resolves on the 204 response without parsing a body', async () => {
      mockNoContent()

      await expect(logout()).resolves.toBeUndefined()

      expect(lastRequest().path).toBe('/api/accounts/logout')
      expect(lastRequest().init.method).toBe('POST')
    })
  })

  it('clears the stored token and notifies on a 401 response', async () => {
    const onUnauthorized = vi.fn()
    useAuth().setOnUnauthorized(onUnauthorized)
    await signIn()

    mockResponse(401, { title: 'Unauthorized', detail: 'Token expired', status: 401 })
    const error = await expectRejection(getProfile())

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('Token expired')
    expect(error.status).toBe(401)
    expect(onUnauthorized).toHaveBeenCalledTimes(1)
    expect(useAuth().token.value).toBeNull()
    expect(sessionStorage.getItem('auth.token')).toBeNull()

    mockResponse(200, profile)
    await getProfile()

    expect(authHeader()).toBeNull()
  })

  it('does not report an unauthorized session when no token was sent', async () => {
    const onUnauthorized = vi.fn()
    useAuth().setOnUnauthorized(onUnauthorized)
    mockResponse(401, { title: 'Unauthorized', detail: 'Invalid e-mail or password', status: 401 })

    const error = await expectRejection(login('ada@example.com', 'wrong'))

    expect(error.message).toBe('Invalid e-mail or password')
    expect(onUnauthorized).not.toHaveBeenCalled()
  })

  it('maps a 503 account response to the availability message', async () => {
    mockResponse(503, { title: 'Service Unavailable', detail: 'account-service is down', status: 503 })

    const error = await expectRejection(login('ada@example.com', 'secret1234'))

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe(UNAVAILABLE_MESSAGE)
    expect(error.status).toBe(503)
    expect(error.message).not.toContain('account-service')
  })

  it('maps a network failure to the availability message', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'))

    const error = await expectRejection(getProfile())

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe(UNAVAILABLE_MESSAGE)
    expect(error.status).toBe(0)
  })

  it('maps an unparseable error body to the availability message', async () => {
    mockResponse(500, '<html>Boom</html>', true)

    const error = await expectRejection(register({ email: 'ada@example.com', displayName: 'Ada', password: 'secret1234' }))

    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe(UNAVAILABLE_MESSAGE)
    expect(error.status).toBe(500)
  })
})
