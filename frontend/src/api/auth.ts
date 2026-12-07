import { request, requestVoid, type RequestOptions } from './http'

export { ApiError } from './http'

/**
 * Roles the gateway forwards in its `X-User-Role` header (issue #143). `ORGANIZER` may manage
 * events, `CUSTOMER` may only book tickets.
 */
export type UserRole = 'ORGANIZER' | 'CUSTOMER'

/**
 * Successful login (issue #113): the signed token, its lifetime in seconds and the display name.
 * `role` is read from the login response rather than from the JWT (#182) and stays absent until
 * account-service adds it to `TokenResponse`, so callers must treat a missing role as "not an
 * organizer".
 */
export interface AuthResult {
  token: string
  expiresInSeconds: number
  displayName: string
  role?: UserRole
}

/** Profile of the authenticated customer (issue #117). Never carries a password. */
export interface Profile {
  email: string
  displayName: string
}

/** Registration payload (req 1.1-1.3). The password is sent, never logged or echoed back. */
export interface RegistrationInput {
  email: string
  displayName: string
  password: string
}

/** Created account returned by the register endpoint. */
export interface Account {
  id: number
  email: string
  displayName: string
}

/** Shown for 5xx, unparseable bodies and network failures on account calls (N4). */
export const UNAVAILABLE_MESSAGE = 'Accounts are temporarily unavailable'

function jsonRequest(method: string, body: object): RequestOptions {
  return {
    method,
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
    unavailableMessage: UNAVAILABLE_MESSAGE,
  }
}

export function register(input: RegistrationInput): Promise<Account> {
  return request<Account>('/api/accounts/register', jsonRequest('POST', input))
}

export function login(email: string, password: string): Promise<AuthResult> {
  return request<AuthResult>('/api/accounts/login', jsonRequest('POST', { email, password }))
}

/** Stateless no-op on the server (2.4): the client disposes the token, see `useAuth.logout()`. */
export function logout(): Promise<void> {
  return requestVoid('/api/accounts/logout', { method: 'POST', unavailableMessage: UNAVAILABLE_MESSAGE })
}

export function getProfile(): Promise<Profile> {
  return request<Profile>('/api/accounts/me', { unavailableMessage: UNAVAILABLE_MESSAGE })
}

export function updateDisplayName(displayName: string): Promise<Profile> {
  return request<Profile>('/api/accounts/me', jsonRequest('PATCH', { displayName }))
}

export function changePassword(currentPassword: string, newPassword: string): Promise<void> {
  return requestVoid('/api/accounts/me/password', jsonRequest('PUT', { currentPassword, newPassword }))
}
