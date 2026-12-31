import { test } from 'node:test'
import assert from 'node:assert/strict'
import { NOT_A_DEMO, describeExpiry, fetchDemoConfig, formatUtc, parseDemoConfig } from '../src/demoConfig.ts'

const DEMO = {
  enabled: true,
  retentionDays: 7,
  sampleResumes: [{ id: 'backend-engineer', title: 'Alex Example - Senior Backend Engineer' }],
  sampleJobDescriptions: [{ id: 'senior-backend-engineer', title: 'Senior Backend Engineer', text: 'Senior Backend Engineer...' }],
}

test('reads a well-formed demo description', () => {
  assert.deepEqual(parseDemoConfig(DEMO), DEMO)
})

test('keeps only the fields it knows', () => {
  const parsed = parseDemoConfig({
    ...DEMO,
    extra: 'x',
    sampleResumes: [{ id: 'a', title: 'A', text: 'not shown' }],
  })
  assert.deepEqual(parsed.sampleResumes, [{ id: 'a', title: 'A' }])
  assert.equal('extra' in parsed, false)
})

test('anything else is not a demo', () => {
  for (const value of [
    null,
    'demo',
    [],
    { enabled: false },
    { enabled: 'true', retentionDays: 7, sampleResumes: [], sampleJobDescriptions: [] },
    { ...DEMO, retentionDays: 0 },
    { ...DEMO, retentionDays: 1.5 },
    { ...DEMO, sampleResumes: [{ id: 1, title: 'A' }] },
    { ...DEMO, sampleJobDescriptions: [{ id: 'a', title: 'A' }] },
    { ...DEMO, sampleJobDescriptions: 'none' },
  ]) {
    assert.deepEqual(parseDemoConfig(value), NOT_A_DEMO, JSON.stringify(value))
  }
  assert.equal(Object.isFrozen(NOT_A_DEMO), true)
})

test('a failed or malformed response is not a demo', async () => {
  const original = globalThis.fetch
  try {
    globalThis.fetch = (async () => {
      throw new TypeError('Failed to fetch')
    }) as typeof fetch
    assert.deepEqual(await fetchDemoConfig(), NOT_A_DEMO)
    globalThis.fetch = (async () => new Response('not json', { status: 200 })) as typeof fetch
    assert.deepEqual(await fetchDemoConfig(), NOT_A_DEMO)
    globalThis.fetch = (async () => new Response(JSON.stringify(DEMO), { status: 500 })) as typeof fetch
    assert.deepEqual(await fetchDemoConfig(), NOT_A_DEMO)
    globalThis.fetch = (async () => new Response(JSON.stringify(DEMO), { status: 200 })) as typeof fetch
    assert.deepEqual(await fetchDemoConfig(), DEMO)
  } finally {
    globalThis.fetch = original
  }
})

test('dates are always shown in UTC, whatever the viewer\'s zone', () => {
  assert.equal(formatUtc(new Date('2027-01-07T10:15:30.123456Z')), '2027-01-07 at 10:15 UTC')
  assert.equal(formatUtc(new Date('2027-01-07T23:59:59+05:00')), '2027-01-07 at 18:59 UTC')
})

test('describes the time left before deletion', () => {
  const now = new Date('2027-01-01T00:00:00Z')
  assert.equal(
    describeExpiry('2027-01-08T00:00:00Z', now),
    'This account and everything in it will be deleted on 2027-01-08 at 00:00 UTC (7 days from now).',
  )
  assert.match(describeExpiry('2027-01-02T00:00:00Z', now) ?? '', /\(1 day from now\)/)
  // Just after registering: not rounded down to a misleading "6 days".
  assert.match(describeExpiry('2027-01-07T23:59:59Z', now) ?? '', /\(6 days and 23 hours from now\)/)
  assert.match(describeExpiry('2027-01-02T01:30:00Z', now) ?? '', /\(1 day and 1 hour from now\)/)
  assert.match(describeExpiry('2027-01-01T23:59:59Z', now) ?? '', /\(23 hours from now\)/)
  assert.match(describeExpiry('2027-01-01T01:00:00Z', now) ?? '', /\(1 hour from now\)/)
  assert.match(describeExpiry('2027-01-01T00:00:01Z', now) ?? '', /\(less than an hour from now\)/)
  assert.equal(
    describeExpiry('2027-01-01T00:00:00Z', now),
    'This account expired on 2027-01-01 at 00:00 UTC and is being deleted.',
  )
})

test('no notice for an account that never expires or an unreadable date', () => {
  const now = new Date('2027-01-01T00:00:00Z')
  assert.equal(describeExpiry(null, now), null)
  assert.equal(describeExpiry(undefined, now), null)
  assert.equal(describeExpiry('soon', now), null)
})
