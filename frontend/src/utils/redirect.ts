/**
 * Safe post-login redirect helpers (issue #265, part of #261 req 5.3).
 *
 * A `?redirect=` value arrives from a URL, so it is attacker-controlled and must never be able to
 * leave the app. Only same-origin absolute paths are trusted: a leading `/` is required and a
 * protocol-relative `//host` is rejected, exactly as the router guard already does. Keeping the rule
 * here gives the guard, the login form and the register form a single source of truth, and the
 * module imports nothing so it can be used from any of them without creating a cycle.
 */

/** The redirect value itself, only when it is a safe in-app path, otherwise `null`. */
export function safeRedirect(redirect: unknown): string | null {
  if (typeof redirect !== 'string' || !redirect.startsWith('/') || redirect.startsWith('//')) {
    return null
  }
  return redirect
}

/**
 * A `RouterLink` query object that forwards `?redirect=` onward (login → register → login) while
 * dropping unsafe values, so an unsafe target degrades to the plain destination instead of being
 * carried along.
 */
export function redirectQuery(redirect: unknown): Record<string, string> {
  const safe = safeRedirect(redirect)
  return safe === null ? {} : { redirect: safe }
}
