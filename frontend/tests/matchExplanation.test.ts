import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  NOT_EVIDENCED_CAVEAT,
  SCORE_INTERPRETATION,
  SIMILARITY_INTERPRETATION,
  describeCoverage,
  describeRequirementReason,
  describeRequirementStatus,
  describeScoringVersion,
  isRequirementEvidence,
  requirementCoverage,
} from '../src/matchExplanation.ts'
import type { RequirementEvidence } from '../src/matchExplanation.ts'

const requirement = (
  skill: string,
  importance: RequirementEvidence['importance'],
  status: RequirementEvidence['status'],
  reason: string | null = null,
): RequirementEvidence => ({ skill, importance, status, reason, evidence: [] })

test('never presents the score as a hiring or ATS probability', () => {
  assert.match(SCORE_INTERPRETATION, /uncalibrated/i)
  assert.match(SCORE_INTERPRETATION, /not a probability of being hired or of passing an applicant tracking system/)
  assert.match(SCORE_INTERPRETATION, /does not verify your skills/)
  assert.match(SIMILARITY_INTERPRETATION, /Uncalibrated: not a probability/)
  assert.match(SIMILARITY_INTERPRETATION, /does not change the score/)
  assert.match(NOT_EVIDENCED_CAVEAT, /not that you lack it/)
})

test('accepts only well-formed requirement evidence', () => {
  assert.equal(isRequirementEvidence(requirement('java', 'REQUIRED', 'EVIDENCED')), true)
  assert.equal(isRequirementEvidence({ ...requirement('java', 'REQUIRED', 'EVIDENCED'), status: 'MAYBE' }), false)
  assert.equal(isRequirementEvidence({ ...requirement('java', 'OPTIONAL' as never, 'EVIDENCED') }), false)
  assert.equal(isRequirementEvidence({ ...requirement('java', 'REQUIRED', 'EVIDENCED'), evidence: [1] }), false)
  assert.equal(isRequirementEvidence({ ...requirement('java', 'REQUIRED', 'EVIDENCED'), reason: 3 }), false)
  assert.equal(isRequirementEvidence(null), false)
})

test('describes the rules version, each status and each reason', () => {
  assert.match(describeScoringVersion('keyword-v2') ?? '', /counts for a quarter/)
  assert.match(describeScoringVersion('keyword-v1') ?? '', /Original keyword rules/)
  assert.equal(describeScoringVersion(undefined), null)
  assert.equal(describeRequirementStatus('EVIDENCED'), 'Shown in your experience')
  assert.equal(describeRequirementStatus('LISTED_ONLY'), 'Only in a skills list')
  assert.equal(describeRequirementStatus('NOT_EVIDENCED'), 'Not evidenced')
  assert.match(describeRequirementReason('NEGATED') ?? '', /not used/)
  assert.match(describeRequirementReason('ASPIRATIONAL') ?? '', /learning/)
  assert.match(describeRequirementReason('THIRD_PARTY') ?? '', /someone else/)
  assert.match(describeRequirementReason('INSTRUCTION_LIKE') ?? '', /instruction/)
  assert.match(describeRequirementReason('NOT_MENTIONED') ?? '', /not mentioned/)
  assert.equal(describeRequirementReason(null), null)
})

test('counts coverage from the breakdown, or from the skill lists for the original rules', () => {
  const lists = {
    matchedRequiredSkills: ['java', 'docker'],
    missingRequiredSkills: ['kubernetes'],
    matchedPreferredSkills: [],
    missingPreferredSkills: ['aws'],
  }
  const v2 = requirementCoverage({
    ...lists,
    requirements: [
      requirement('docker', 'REQUIRED', 'LISTED_ONLY', 'LISTED_ONLY'),
      requirement('java', 'REQUIRED', 'EVIDENCED'),
      requirement('kubernetes', 'REQUIRED', 'NOT_EVIDENCED', 'NEGATED'),
      requirement('aws', 'PREFERRED', 'NOT_EVIDENCED', 'NOT_MENTIONED'),
    ],
  })
  assert.deepEqual(v2, {
    required: { evidenced: 1, listedOnly: 1, total: 3 },
    preferred: { evidenced: 0, listedOnly: 0, total: 1 },
    evidenceBased: true,
  })
  assert.equal(
    describeCoverage('Required skills', v2.required, true),
    'Required skills: 1 of 3 shown in your experience, 1 only in a skills list',
  )
  const v1 = requirementCoverage(lists)
  assert.equal(v1.evidenceBased, false)
  assert.equal(describeCoverage('Required skills', v1.required, false), 'Required skills: 2 of 3 matched')
  assert.equal(
    describeCoverage('Preferred skills', { evidenced: 0, listedOnly: 0, total: 0 }, true),
    'Preferred skills: none recognised in the job description',
  )
})
