import assert from 'node:assert/strict'
import { test } from 'node:test'

import { isSessionRejection } from '../src/sessionRejection.ts'

// The exact body the backend's JsonAuthenticationEntryPoint sends for a
// missing, malformed, expired or revoked token.
const filterChain401 = { error: 'Authentication is required to access this resource' }

test('a 401 carrying the backend JSON error body ends the session', () => {
  assert.equal(isSessionRejection(401, filterChain401), true)
})

test('a 401 with no JSON body ends the session', () => {
  assert.equal(isSessionRejection(401, null), true)
})

test('a 401 in the Spring Boot default error page shape ends the session', () => {
  assert.equal(isSessionRejection(401, { status: 401, error: 'Unauthorized', path: '/api/resumes/upload' }), true)
})

test('a controller-level 403 for another user\'s resume is an ordinary error', () => {
  assert.equal(isSessionRejection(403, { error: 'Not authorized to access this resume' }), false)
})

test('the public demo\'s refusals are ordinary errors, shown with their message', () => {
  assert.equal(
    isSessionRejection(403, { error: 'Uploads are turned off in this public demo. Choose one of the sample resumes instead.' }),
    false,
  )
  assert.equal(
    isSessionRejection(403, { error: 'This public demo only accepts its sample job descriptions. Choose one of them instead.' }),
    false,
  )
})

test('a framework 403 with no JSON body ends the session', () => {
  assert.equal(isSessionRejection(403, null), true)
})

test('a framework 403 in the Spring Boot default error page shape ends the session', () => {
  assert.equal(isSessionRejection(403, { status: 403, error: 'Forbidden', path: '/api/resumes/upload' }), true)
})

test('other failures are ordinary errors', () => {
  for (const status of [400, 404, 413, 429, 500, 502, 503]) {
    assert.equal(isSessionRejection(status, { error: 'anything' }), false, `status ${status}`)
    assert.equal(isSessionRejection(status, null), false, `status ${status} without a body`)
  }
})
