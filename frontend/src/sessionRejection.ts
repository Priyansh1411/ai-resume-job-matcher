/**
 * Decides whether a failed protected API call means the session itself is
 * no longer usable - the token is missing, malformed, expired or revoked - so
 * the app should log the user out, rather than show an ordinary inline error.
 *
 * 401: every protected endpoint the frontend calls (upload, profile, match,
 * analysis, logout) answers 401 only from Spring Security's filter chain,
 * never from a controller. So any 401 here means the token was rejected. The
 * backend's JsonAuthenticationEntryPoint returns the app's usual
 * `{ "error": "..." }` JSON for it, so the body can't be what identifies it.
 *
 * 403: a controller-level 403 (a JSON `{ "error": "..." }` body) is a normal
 * error, not a reason to log out. (Another user's resume is answered with 404,
 * exactly like a missing one, so it never reaches here.) Only a framework-generated 403
 * with no JSON body, or Spring Boot's default error page (which carries
 * `status` and `path` fields), is treated as a session problem.
 */
export function isSessionRejection(status: number, data: unknown): boolean {
  if (status === 401) {
    return true
  }
  if (status === 403) {
    return data === null || isFrameworkErrorPage(data)
  }
  return false
}

function isFrameworkErrorPage(value: unknown): boolean {
  if (!value || typeof value !== 'object') {
    return false
  }
  const candidate = value as Record<string, unknown>
  return typeof candidate.status === 'number' && typeof candidate.path === 'string'
}
