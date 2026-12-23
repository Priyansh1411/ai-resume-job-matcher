import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  NO_AI_CAPABILITIES,
  anyExternalAi,
  describeMatchingMode,
  fetchAiCapabilities,
  isAiCapabilities,
} from '../src/aiCapabilities.ts'

test('accepts only a well-formed capabilities object', () => {
  assert.equal(isAiCapabilities({ semanticMatchingAvailable: true, aiAnalysisAvailable: false }), true)
  assert.equal(isAiCapabilities({ semanticMatchingAvailable: 'yes', aiAnalysisAvailable: false }), false)
  assert.equal(isAiCapabilities(null), false)
})

test('offers external AI only when the server has a feature on', () => {
  assert.equal(anyExternalAi(NO_AI_CAPABILITIES), false)
  assert.equal(anyExternalAi({ semanticMatchingAvailable: false, aiAnalysisAvailable: true }), true)
})

test('describes the matching mode that was actually used', () => {
  assert.match(describeMatchingMode('KEYWORD'), /no external AI/)
  assert.match(describeMatchingMode(undefined), /no external AI/)
  assert.match(describeMatchingMode('SEMANTIC'), /uncalibrated/)
  assert.match(describeMatchingMode('KEYWORD_FALLBACK'), /semantic matching was unavailable/)
})

test('treats a failed or malformed capabilities response as no AI', async () => {
  const original = globalThis.fetch
  try {
    globalThis.fetch = (async () => {
      throw new TypeError('Failed to fetch')
    }) as typeof fetch
    assert.deepEqual(await fetchAiCapabilities(), NO_AI_CAPABILITIES)

    globalThis.fetch = (async () => new Response('{"aiAnalysisAvailable":true}', { status: 200 })) as typeof fetch
    assert.deepEqual(await fetchAiCapabilities(), NO_AI_CAPABILITIES)

    globalThis.fetch = (async () =>
      new Response('{"semanticMatchingAvailable":true,"aiAnalysisAvailable":true}', {
        status: 200,
      })) as typeof fetch
    assert.deepEqual(await fetchAiCapabilities(), { semanticMatchingAvailable: true, aiAnalysisAvailable: true })
  } finally {
    globalThis.fetch = original
  }
})
