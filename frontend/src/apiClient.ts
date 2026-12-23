import { isSessionRejection } from './sessionRejection'
import { localStorageTokenStorage } from './tokenStorage'
import type { TokenStorage } from './tokenStorage'

/**
 * Thrown when a protected call is rejected because the session itself is no
 * longer valid - the token is missing, malformed, expired or revoked - rather
 * than a controller-level error (a JSON 403 or 404, e.g. "No resume found with
 * id: ..."), which should surface as a normal error, not a forced logout. See
 * isSessionRejection for how the two are told apart.
 */
export class UnauthorizedError extends Error {}

export type ProtectedFetchOptions = {
  method?: string
  headers?: Record<string, string>
  body?: BodyInit
}

export type ProtectedFetchResult = {
  response: Response
  data: unknown
}

export function createProtectedFetch(tokenStorage: TokenStorage) {
  return async function protectedFetch(
    path: string,
    options: ProtectedFetchOptions = {},
  ): Promise<ProtectedFetchResult> {
    const token = tokenStorage.getToken()
    const headers: Record<string, string> = { ...options.headers }
    if (token) {
      headers.Authorization = `Bearer ${token}`
    }

    const response = await fetch(path, {
      method: options.method ?? 'GET',
      headers,
      body: options.body,
    })

    let data: unknown = null
    try {
      data = await response.json()
    } catch {
      data = null
    }

    if (!response.ok && isSessionRejection(response.status, data)) {
      throw new UnauthorizedError('Your session has expired. Please log in again.')
    }

    return { response, data }
  }
}

export const protectedFetch = createProtectedFetch(localStorageTokenStorage)
