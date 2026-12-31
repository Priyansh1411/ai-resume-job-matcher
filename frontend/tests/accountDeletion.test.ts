import assert from 'node:assert/strict'
import { test } from 'node:test'

import {
  ACCOUNT_DELETED_NOTICE,
  canSubmitAccountDeletion,
  DELETE_CONFIRMATION_PHRASE,
  describeAccountDeletionFailure,
  isConfirmationPhrase,
} from '../src/accountDeletion.ts'
import { isSessionRejection } from '../src/sessionRejection.ts'

const valid = { currentPassword: 'correct-horse-battery-staple', confirmation: 'DELETE' }

test('the confirmation phrase is the one the backend requires', () => {
  assert.equal(DELETE_CONFIRMATION_PHRASE, 'DELETE')
})

test('only the exact phrase confirms: no other case, spacing or wording', () => {
  assert.equal(isConfirmationPhrase('DELETE'), true)
  for (const almost of ['', 'delete', 'Delete', 'DELETE ', ' DELETE', 'DELETE MY ACCOUNT', 'DELET', 'yes']) {
    assert.equal(isConfirmationPhrase(almost), false, `"${almost}" must not confirm`)
  }
})

test('the form can be sent with a password and the exact phrase', () => {
  assert.equal(canSubmitAccountDeletion(valid, false), true)
})

test('the form cannot be sent without a password, or with only spaces', () => {
  assert.equal(canSubmitAccountDeletion({ ...valid, currentPassword: '' }, false), false)
  assert.equal(canSubmitAccountDeletion({ ...valid, currentPassword: '   ' }, false), false)
})

test('the form cannot be sent without the exact phrase', () => {
  assert.equal(canSubmitAccountDeletion({ ...valid, confirmation: 'delete' }, false), false)
  assert.equal(canSubmitAccountDeletion({ ...valid, confirmation: '' }, false), false)
})

test('the form cannot be sent again while a deletion is in flight', () => {
  assert.equal(canSubmitAccountDeletion(valid, true), false)
})

test('a password with surrounding spaces is sent as typed', () => {
  // Only a password that is nothing but spaces is refused; the server checks the rest.
  assert.equal(canSubmitAccountDeletion({ ...valid, currentPassword: ' pass word ' }, false), true)
})

test('an incorrect password says so, and that nothing was deleted', () => {
  const message = describeAccountDeletionFailure(403, 'Current password is incorrect')
  assert.match(message, /incorrect/)
  assert.match(message, /not deleted/)
})

test('too many attempts says how long to wait when the server says', () => {
  assert.match(describeAccountDeletionFailure(429, null, '42'), /wait 42 seconds/)
  assert.match(describeAccountDeletionFailure(429, null, '1'), /wait 1 second before/)
  assert.match(describeAccountDeletionFailure(429, null, '42'), /not deleted/)
})

test('too many attempts falls back to a minute without a usable Retry-After', () => {
  for (const header of [null, '', 'soon', '0', '-5']) {
    assert.match(describeAccountDeletionFailure(429, null, header), /wait a minute/, `header ${header}`)
  }
})

test('a validation error shows the server message, with a fallback', () => {
  const serverMessage = 'Type DELETE to confirm that the account should be permanently deleted'
  assert.equal(describeAccountDeletionFailure(400, serverMessage), serverMessage)
  assert.match(describeAccountDeletionFailure(400, null), /Check the password and confirmation/)
})

test('a temporary failure shows the server message, with a fallback', () => {
  const serverMessage = 'Your account could not be deleted right now. Please try again shortly.'
  assert.equal(describeAccountDeletionFailure(503, serverMessage), serverMessage)
  assert.equal(describeAccountDeletionFailure(503, null), serverMessage)
})

test('any other failure gets a generic message, never the raw server text', () => {
  assert.equal(
    describeAccountDeletionFailure(500, 'java.sql.SQLException: something internal'),
    'Could not delete your account. Please try again.',
  )
  assert.equal(describeAccountDeletionFailure(404, null), 'Could not delete your account. Please try again.')
})

test('the success notice says the deletion was permanent and the session ended', () => {
  assert.match(ACCOUNT_DELETED_NOTICE, /permanently deleted/)
  assert.match(ACCOUNT_DELETED_NOTICE, /logged out/)
})

test('an incorrect password is an ordinary error, never mistaken for an ended session', () => {
  // The exact body AccountController sends: the user stays logged in and can retry.
  assert.equal(isSessionRejection(403, { error: 'Current password is incorrect' }), false)
  assert.equal(isSessionRejection(429, { error: 'Too many requests. Please try again later.' }), false)
})

test('a deleted account\'s token is answered as an ended session', () => {
  // What every other session of a deleted account receives from the filter chain.
  assert.equal(isSessionRejection(401, { error: 'Authentication is required to access this resource' }), true)
})
