import assert from 'node:assert/strict'
import { test } from 'node:test'

import {
  MAX_JOB_DESCRIPTION_CHARACTERS,
  MIN_JOB_DESCRIPTION_CHARACTERS,
  isJobDescriptionTooShort,
  isJobDescriptionValid,
} from '../src/jobDescriptionRules.ts'

// The same boundaries as the backend's JobDescriptionTextValidatorTest, so
// the frontend never enables Analyze Match for text the API would reject.

test('limits match the backend', () => {
  assert.equal(MIN_JOB_DESCRIPTION_CHARACTERS, 100)
  assert.equal(MAX_JOB_DESCRIPTION_CHARACTERS, 5000)
})

test('exactly the minimum and exactly the maximum are valid', () => {
  assert.equal(isJobDescriptionValid('a'.repeat(100)), true)
  assert.equal(isJobDescriptionValid('a'.repeat(5000)), true)
})

test('one below the minimum or one above the maximum is invalid', () => {
  assert.equal(isJobDescriptionValid('a'.repeat(99)), false)
  assert.equal(isJobDescriptionValid('a'.repeat(5001)), false)
})

test('the minimum ignores surrounding whitespace, the maximum does not', () => {
  assert.equal(isJobDescriptionValid('   ' + 'a'.repeat(99) + '\n\n\t '), false)
  assert.equal(isJobDescriptionTooShort('   ' + 'a'.repeat(99) + '\n\n\t '), true)
  assert.equal(isJobDescriptionValid('a'.repeat(100) + ' '.repeat(4900)), true)
  assert.equal(isJobDescriptionValid('a'.repeat(100) + ' '.repeat(4901)), false)
})

test('no-break spaces and other Unicode whitespace are trimmed', () => {
  const ws = '\u00A0\u1680\u2000\u200A\u2007\u202F\u205F\u3000\uFEFF\u2028\u2029\u000B\f'
  assert.equal(isJobDescriptionValid(ws + 'a'.repeat(99) + ws), false)
  assert.equal(isJobDescriptionValid('\u200B' + 'a'.repeat(99)), true)
})

test('characters are UTF-16 code units, as the backend counts them', () => {
  const emoji = '\u{1F600}'
  assert.equal(emoji.length, 2)
  assert.equal(isJobDescriptionValid(emoji.repeat(50)), true)
  assert.equal(isJobDescriptionValid(emoji.repeat(49) + 'a'), false)
  assert.equal(isJobDescriptionValid(emoji.repeat(2500)), true)
  assert.equal(isJobDescriptionValid(emoji.repeat(2500) + 'a'), false)
})

test('empty text is invalid but not flagged as too short', () => {
  assert.equal(isJobDescriptionValid(''), false)
  assert.equal(isJobDescriptionTooShort(''), false)
})
