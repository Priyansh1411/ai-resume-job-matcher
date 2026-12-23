import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  describeMissingReason,
  describePriority,
  describeRemovals,
  emptySectionMessage,
  isResumeAnalysisResult,
  isWithheld,
  strengthsToShow,
  suggestionsToShow,
} from '../src/analysisView.ts'

const grounded = {
  strengths: ['Java services'],
  gaps: ['No AWS shown'],
  suggestions: ['Quantify the work', 'Tidy formatting'],
  notice: null,
  summary: 'A partial fit.',
  evidencedStrengths: [{ point: 'Java services', evidence: 'Built Java services' }],
  prioritizedSuggestions: [
    { priority: 2, text: 'Tidy formatting' },
    { priority: 1, text: 'Quantify the work' },
  ],
  limitations: ['Short resume'],
  missingRequirements: [{ skill: 'kubernetes', importance: 'REQUIRED', reason: 'NEGATED' }],
  removedItems: [{ section: 'strengths', reason: 'EVIDENCE_NOT_IN_RESUME' }],
  scoringVersion: 'keyword-v2',
  generatedBy: 'external-ai',
}

test('accepts the grounded response and the original one', () => {
  assert.equal(isResumeAnalysisResult(grounded), true)
  assert.equal(isResumeAnalysisResult({ strengths: [], gaps: [], suggestions: [] }), true)
})

test('rejects malformed fields instead of rendering them', () => {
  assert.equal(isResumeAnalysisResult({ ...grounded, strengths: [1] }), false)
  assert.equal(isResumeAnalysisResult({ ...grounded, evidencedStrengths: [{ point: 'p' }] }), false)
  assert.equal(isResumeAnalysisResult({ ...grounded, prioritizedSuggestions: [{ priority: 4, text: 't' }] }), false)
  assert.equal(isResumeAnalysisResult({ ...grounded, prioritizedSuggestions: [{ priority: 1.5, text: 't' }] }), false)
  assert.equal(isResumeAnalysisResult({ ...grounded, removedItems: [{ section: 's' }] }), false)
  assert.equal(isResumeAnalysisResult({ ...grounded, missingRequirements: [{ skill: 'x', importance: 'REQUIRED', reason: 1 }] }), false)
  assert.equal(isResumeAnalysisResult({ ...grounded, summary: 5 }), false)
  assert.equal(isResumeAnalysisResult(null), false)
})

test('shows quoted strengths when the server checked them, plain text otherwise', () => {
  assert.deepEqual(strengthsToShow(grounded), [{ point: 'Java services', evidence: 'Built Java services' }])
  assert.deepEqual(strengthsToShow({ strengths: ['Old'], gaps: [], suggestions: [] }), [{ point: 'Old', evidence: null }])
  // An empty checked list means everything was removed: never fall back to unchecked text.
  assert.deepEqual(strengthsToShow({ ...grounded, evidencedStrengths: [] }), [])
})

test('orders suggestions by priority and labels it', () => {
  assert.deepEqual(suggestionsToShow(grounded).map((s) => s.text), ['Quantify the work', 'Tidy formatting'])
  assert.deepEqual(suggestionsToShow({ strengths: [], gaps: [], suggestions: ['a'] }), [{ priority: null, text: 'a' }])
  assert.equal(describePriority(1), 'High priority')
  assert.equal(describePriority(3), 'Lower priority')
  assert.equal(describePriority(null), null)
})

test('says what was removed and why, without the removed text', () => {
  assert.equal(describeRemovals(undefined), null)
  assert.equal(describeRemovals([]), null)
  assert.equal(
    describeRemovals([{ section: 'strengths', reason: 'EVIDENCE_NOT_IN_RESUME' }]),
    '1 item from the AI was removed because it quoted text that is not in your resume.',
  )
  assert.equal(
    describeRemovals([
      { section: 'summary', reason: 'HIRING_DECISION' },
      { section: 'gaps', reason: 'PERSONAL_ATTRIBUTE' },
      { section: 'strengths', reason: 'UNKNOWN_FUTURE_REASON' },
    ]),
    '3 items from the AI were removed because they made or predicted a hiring decision; referred to personal attributes; failed a check.',
  )
  assert.match(describeMissingReason('NEGATED'), /not used/)
  assert.equal(describeMissingReason(null), 'not matched')
})

test('an emptied section says the checks emptied it, not that the AI found nothing', () => {
  const removed = [{ section: 'gaps', reason: 'CONTRADICTS_RESUME' }]
  assert.equal(emptySectionMessage('gaps', removed, 'No gaps identified'), 'None left after the checks described above')
  assert.equal(emptySectionMessage('suggestions', removed, 'No suggestions available'), 'No suggestions available')
  assert.equal(emptySectionMessage('gaps', undefined, 'No gaps identified'), 'No gaps identified')
})

test('the Batch 5A reasons have their own wording', () => {
  assert.equal(
    describeRemovals([
      { section: 'strengths', reason: 'SKILL_ONLY_LISTED' },
      { section: 'strengths', reason: 'EVIDENCE_TOO_WEAK' },
      { section: 'summary', reason: 'SCORE_OR_RANKING' },
    ]),
    '3 items from the AI were removed because they treated a skill your resume only lists as experience; ' +
      'quoted too little of your resume to show anything; gave a score or ranking (the keyword score is the only score).',
  )
})

test('a withheld reply is recognised, explained by the notice, and never reads as "nothing found"', () => {
  const withheld = {
    ...grounded,
    summary: null,
    strengths: [],
    gaps: [],
    suggestions: [],
    evidencedStrengths: [],
    prioritizedSuggestions: [],
    limitations: [],
    removedItems: [{ section: 'analysis', reason: 'FOLLOWS_DOCUMENT_INSTRUCTION' }],
    notice: 'The AI\'s reply was withheld because it appeared to follow instructions found inside the documents.',
  }
  assert.equal(isResumeAnalysisResult(withheld), true)
  assert.equal(isWithheld(withheld), true)
  assert.equal(isWithheld(grounded), false)
  // The server notice explains it; it is not counted as removed items.
  assert.equal(describeRemovals(withheld.removedItems), null)
  for (const [section, none] of [
    ['strengths', 'No strengths that could be checked against your resume'],
    ['gaps', 'No gaps identified'],
    ['suggestions', 'No suggestions available'],
  ]) {
    assert.equal(
      emptySectionMessage(section, withheld.removedItems, none),
      'Not shown: the AI reply was withheld (see the note above)',
    )
  }
})

test('an unknown future reason still reads as a failed check', () => {
  assert.equal(
    describeRemovals([{ section: 'gaps', reason: 'SOMETHING_NEW' }]),
    '1 item from the AI was removed because it failed a check.',
  )
})
