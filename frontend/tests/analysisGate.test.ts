import assert from 'node:assert/strict'
import { test } from 'node:test'

import { analysisGate, CLEARED_INPUTS, resultsAreStale, resultsSurviveDeletion } from '../src/analysisGate.ts'
import type { AnalysisGateInput } from '../src/analysisGate.ts'
import { createInFlightGuard } from '../src/inFlightGuard.ts'
import { emptySectionMessage, describeRemovals } from '../src/analysisView.ts'

// The state App renders the Generate AI Analysis button from, after a
// successful Analyze Match with consent given.
const JD = 'Senior Backend Engineer. Requirements: Java, Spring Boot, MySQL, Docker and Kubernetes in production.'
const ready: AnalysisGateInput = {
  hasUpload: true,
  matchStatus: 'success',
  matchedJobDescription: JD,
  jobDescription: JD,
  analysisStatus: 'idle',
  useExternalAi: true,
  analyzedResumeGone: false,
  busy: false,
}

test('ready: enabled, no hint, "Generate AI Analysis"', () => {
  assert.deepEqual(analysisGate(ready), { enabled: true, hint: null, label: 'Generate AI Analysis' })
})

test('consent: without "Use external AI" it is disabled and says why, whatever else holds', () => {
  for (const state of [ready, { ...ready, analysisStatus: 'error' as const }, { ...ready, jobDescription: 'edited' }]) {
    const gate = analysisGate({ ...state, useExternalAi: false })
    assert.equal(gate.enabled, false)
    assert.equal(gate.hint, 'consent')
  }
})

test('stale results: an edited job description disables it until Analyze Match runs again', () => {
  const edited = { ...ready, jobDescription: JD + ' Also Terraform.' }
  assert.equal(resultsAreStale(edited), true)
  assert.deepEqual(analysisGate(edited), { enabled: false, hint: 'stale', label: 'Generate AI Analysis' })
  // Editing it back to exactly what was matched makes the results current again.
  assert.equal(resultsAreStale({ ...edited, jobDescription: JD }), false)
  // No match yet, or a failed one, is not "stale".
  assert.equal(resultsAreStale({ ...edited, matchStatus: 'error' }), false)
  assert.equal(resultsAreStale({ ...edited, matchedJobDescription: null }), false)
})

test('duplicate requests: disabled while an analysis or the match sequence is running', () => {
  assert.deepEqual(analysisGate({ ...ready, analysisStatus: 'loading' }), {
    enabled: false,
    hint: null,
    label: 'Generating AI Analysis...',
  })
  assert.equal(analysisGate({ ...ready, busy: true }).enabled, false)
  // And if a second click gets through anyway, the in-flight guard starts only one request.
  const guard = createInFlightGuard()
  const first = guard.tryStart()
  assert.notEqual(first, null)
  assert.equal(guard.tryStart(), null)
})

test('AI errors: a failed analysis can be retried, and says so', () => {
  assert.deepEqual(analysisGate({ ...ready, analysisStatus: 'error' }), {
    enabled: true,
    hint: null,
    label: 'Retry AI Analysis',
  })
  const guard = createInFlightGuard()
  const token = guard.tryStart()
  assert.notEqual(token, null)
  guard.finish(token!)
  assert.notEqual(guard.tryStart(), null)
})

test('deleted resume: the analysed resume gone means no retry, a hint, and no "Retry" label', () => {
  const gone = { ...ready, analysisStatus: 'error' as const, analyzedResumeGone: true }
  assert.deepEqual(analysisGate(gone), { enabled: false, hint: 'gone', label: 'Generate AI Analysis' })
  // Results on screen are dropped only when the resume they describe is the one deleted.
  assert.equal(resultsSurviveDeletion('resume-1', 'resume-1'), false)
  assert.equal(resultsSurviveDeletion('resume-1', 'resume-2'), true)
  assert.equal(resultsSurviveDeletion(null, 'resume-2'), true)
  assert.equal(resultsSurviveDeletion(undefined, 'resume-2'), true)
})

test('nothing to analyse: no upload, no successful match or no matched text keeps it disabled', () => {
  assert.equal(analysisGate({ ...ready, hasUpload: false }).enabled, false)
  assert.equal(analysisGate({ ...ready, matchStatus: 'error' }).enabled, false)
  assert.equal(analysisGate({ ...ready, matchedJobDescription: null }).enabled, false)
})

test('logout and account switch: inputs return to empty, consent is off, and late replies are discarded', () => {
  // sampleResumeId added with the public demo: a chosen sample resume is cleared like a file.
  assert.deepEqual({ ...CLEARED_INPUTS }, { resumeFile: null, sampleResumeId: null, jobDescription: '', useExternalAi: false })
  assert.equal(Object.isFrozen(CLEARED_INPUTS), true)
  // The next account starts without consent, so nothing can be sent for it by default.
  const nextAccount = { ...ready, useExternalAi: CLEARED_INPUTS.useExternalAi, hasUpload: false }
  assert.equal(analysisGate(nextAccount).enabled, false)
  assert.equal(analysisGate(nextAccount).hint, 'consent')
  // A request still in flight at logout belongs to the old session: cancel()
  // (App's resetResults) makes its token stale, so its reply is not applied.
  const guard = createInFlightGuard()
  const token = guard.tryStart()!
  guard.cancel()
  assert.equal(guard.isCurrent(token), false)
  const newToken = guard.tryStart()
  assert.notEqual(newToken, null)
  guard.finish(token)
  assert.equal(guard.isCurrent(newToken!), true)
})

test('rejected items and safe empty states: an emptied or withheld section never reads as "nothing found"', () => {
  const removed = [{ section: 'gaps', reason: 'CONTRADICTS_RESUME' }]
  assert.equal(emptySectionMessage('gaps', removed, 'No gaps identified'), 'None left after the checks described above')
  assert.equal(emptySectionMessage('gaps', [], 'No gaps identified'), 'No gaps identified')
  const withheld = [{ section: 'analysis', reason: 'FOLLOWS_DOCUMENT_INSTRUCTION' }]
  assert.match(emptySectionMessage('suggestions', withheld, 'No suggestions available'), /withheld/)
  assert.equal(describeRemovals(withheld), null)
  assert.match(describeRemovals(removed) ?? '', /contradicted your resume/)
})
