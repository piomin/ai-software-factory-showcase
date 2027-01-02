/**
 * Shared `fetch` wrapper for the typed API clients. Adds the `Authorization: Bearer <token>`
 * header when a token is available, parses RFC 9457 Problem Details responses and maps every
 * failure to an {@link ApiError} so no caller has to handle raw network errors (N3/N4).
 *
 * The token is supplied through an auth context registered by the composable that owns it
 * (`useAuth`). Keeping the dependency in that direction means this module never imports
 * `useAuth`, so the api layer stays free of circular imports, and neither the token nor any
 * request body is ever logged.
 */

/**
 * Error carrying the RFC 9457 Problem Details returned by the services. `message` is the
 * human-readable text to show the user: the server `detail` when the response is a parseable
 * 4xx, or the availability message for 5xx, unparseable bodies and network failures (N3).
 * `status` is the HTTP status, or 0 when no response was received at all. `unavailableSeats`
 * carries the seats a 409 seat-conflict problem lists under its `unavailableSeats` property so
 * callers can drop them from the selection; it is empty for every other error. `fieldErrors`
 * carries the `errors` map a 400 validation problem lists under its `errors` property, mapping
 * each rejected field to its message, and is empty for every other error.
 */
export class ApiError extends Error {
  readonly title: string
  readonly detail: string
  readonly status: number
  readonly unavailableSeats: UnavailableSeat[]
  readonly fieldErrors: Record<string, string>

  constructor(
    message: string,
    title: string,
    detail: string,
    status: number,
    unavailableSeats: UnavailableSeat[] = [],
    fieldErrors: Record<string, string> = {},
  ) {
    super(message)
    this.name = 'ApiError'
    this.title = title
    this.detail = detail
    this.status = status
    this.unavailableSeats = unavailableSeats
    this.fieldErrors = fieldErrors
  }
}

/** A seat the service refused to hold, as the 409 Problem Details reports it (#156). */
export interface UnavailableSeat {
  id: number
  sectorName: string
  row: string
  number: number
  status: string
}

/**
 * Whether repeating the failed call could change the answer (#324): a 5xx, an unparseable body and a
 * network failure (`status` 0) yes, a 4xx the service answered deliberately no. Load-error renderers
 * use it to decide whether they may offer a `Try again` button at all.
 */
export function isRetryableError(reason: unknown): boolean {
  return !(reason instanceof ApiError && reason.status >= 400 && reason.status < 500)
}

/** Fallback shown when a module does not pass its own {@link RequestOptions.unavailableMessage}. */
export const DEFAULT_UNAVAILABLE_MESSAGE = 'The service is temporarily unavailable'

/** How the helper reaches the current token and how it reports an expired/rejected one. */
export interface AuthContext {
  getToken: () => string | null
  onUnauthorized?: () => void
}

export interface RequestOptions extends RequestInit {
  /** Message used for 5xx, unparseable bodies and network failures. */
  unavailableMessage?: string
}

interface ProblemDetails {
  title: string
  detail: string
  unavailableSeats: UnavailableSeat[]
  fieldErrors: Record<string, string>
}

let authContext: AuthContext | null = null

/**
 * Registers (or with `null` removes) the context used to attach the Bearer token. Passing the
 * getters instead of importing the token store avoids an api -> composable -> api cycle.
 */
export function registerAuthContext(context: AuthContext | null): void {
  authContext = context
}

/** Requests a resource and parses its JSON body. */
export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const response = await execute(path, options)
  try {
    return (await response.json()) as T
  } catch {
    throw unavailable(response.status, options.unavailableMessage)
  }
}

/**
 * Sends a request whose response has no body (204). An empty body must not be mistaken for an
 * outage, so it is never parsed.
 */
export async function requestVoid(path: string, options: RequestOptions = {}): Promise<void> {
  await execute(path, options)
}

async function execute(path: string, options: RequestOptions): Promise<Response> {
  const { unavailableMessage, ...init } = options
  const token = authContext?.getToken() ?? null
  let response: Response
  try {
    response = await fetch(path, withAuthorization(init, token))
  } catch {
    throw unavailable(0, unavailableMessage)
  }
  if (response.ok) {
    return response
  }
  if (response.status === 401 && token !== null && token !== '') {
    authContext?.onUnauthorized?.()
  }
  const problem = await readProblem(response)
  if (response.status >= 500 || problem === null) {
    throw unavailable(response.status, unavailableMessage)
  }
  throw new ApiError(
    problem.detail,
    problem.title,
    problem.detail,
    response.status,
    problem.unavailableSeats,
    problem.fieldErrors,
  )
}

function withAuthorization(init: RequestInit, token: string | null): RequestInit {
  if (token === null || token === '') {
    return init
  }
  const headers = new Headers(init.headers)
  headers.set('Authorization', `Bearer ${token}`)
  return { ...init, headers }
}

async function readProblem(response: Response): Promise<ProblemDetails | null> {
  try {
    const body: unknown = await response.json()
    if (typeof body !== 'object' || body === null) {
      return null
    }
    const problem = body as Record<string, unknown>
    const detail = typeof problem.detail === 'string' ? problem.detail : null
    if (detail === null) {
      return null
    }
    const title = typeof problem.title === 'string' ? problem.title : 'Error'
    return {
      title,
      detail,
      unavailableSeats: readUnavailableSeats(problem.unavailableSeats),
      fieldErrors: readFieldErrors(problem.errors),
    }
  } catch {
    return null
  }
}

/**
 * Narrows the optional `unavailableSeats` array of a problem body from unknown into
 * {@link UnavailableSeat}s, skipping entries whose shape does not match.
 */
function readUnavailableSeats(value: unknown): UnavailableSeat[] {
  if (!Array.isArray(value)) {
    return []
  }
  const seats: UnavailableSeat[] = []
  for (const entry of value) {
    if (typeof entry !== 'object' || entry === null) {
      continue
    }
    const seat = entry as Record<string, unknown>
    if (
      typeof seat.id === 'number' &&
      typeof seat.sectorName === 'string' &&
      typeof seat.row === 'string' &&
      typeof seat.number === 'number' &&
      typeof seat.status === 'string'
    ) {
      seats.push({
        id: seat.id,
        sectorName: seat.sectorName,
        row: seat.row,
        number: seat.number,
        status: seat.status,
      })
    }
  }
  return seats
}

/**
 * Narrows the optional `errors` map of a 400 validation problem from unknown into a
 * field-to-message record, skipping entries that are not plain string pairs.
 */
function readFieldErrors(value: unknown): Record<string, string> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    return {}
  }
  const fieldErrors: Record<string, string> = {}
  for (const [field, message] of Object.entries(value as Record<string, unknown>)) {
    if (typeof message === 'string') {
      fieldErrors[field] = message
    }
  }
  return fieldErrors
}

function unavailable(status: number, unavailableMessage?: string): ApiError {
  const message = unavailableMessage ?? DEFAULT_UNAVAILABLE_MESSAGE
  return new ApiError(message, 'Service Unavailable', message, status)
}
