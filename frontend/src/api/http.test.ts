import { describe, it, expect } from 'vitest'

import { ApiError, isRetryableError } from './http'

function apiError(status: number): ApiError {
  return new ApiError('Problem', 'Problem', 'detail', status)
}

describe('isRetryableError', () => {
  it('offers a retry for a server-side failure and for a call that never got a response', () => {
    expect(isRetryableError(apiError(503))).toBe(true)
    expect(isRetryableError(apiError(0))).toBe(true)
    expect(isRetryableError(new TypeError('Failed to fetch'))).toBe(true)
  })

  it('refuses a retry for a 4xx the service answered on purpose (#324)', () => {
    expect(isRetryableError(apiError(401))).toBe(false)
    expect(isRetryableError(apiError(403))).toBe(false)
    expect(isRetryableError(apiError(404))).toBe(false)
    expect(isRetryableError(apiError(409))).toBe(false)
    expect(isRetryableError(apiError(400))).toBe(false)
  })
})
