// How a match result is explained to the candidate: what the score means and
// what it does not, and how each requirement is supported by the resume.
// Pure functions, so they can be tested without a browser.

export type RequirementEvidence = {
  skill: string
  importance: 'REQUIRED' | 'PREFERRED'
  status: 'EVIDENCED' | 'LISTED_ONLY' | 'NOT_EVIDENCED'
  reason: string | null
  evidence: string[]
}

export const SCORE_INTERPRETATION =
  'An uncalibrated skill-coverage score: the share of the skills this tool recognised in the job ' +
  'description that your resume shows, with required skills counting double. It is not a probability ' +
  'of being hired or of passing an applicant tracking system, and it does not verify your skills.'

export const SIMILARITY_INTERPRETATION =
  'How similar the two texts are overall, as measured by the external AI provider. Uncalibrated: not a ' +
  'probability, not comparable across job descriptions, and it does not change the score above.'

export const NOT_EVIDENCED_CAVEAT =
  'Not evidenced means your resume does not show the skill, not that you lack it. If you have it, ' +
  'say where you used it.'

const IMPORTANCES = new Set(['REQUIRED', 'PREFERRED'])
const STATUSES = new Set(['EVIDENCED', 'LISTED_ONLY', 'NOT_EVIDENCED'])

export function isRequirementEvidence(value: unknown): value is RequirementEvidence {
  if (!value || typeof value !== 'object') {
    return false
  }
  const candidate = value as Record<string, unknown>
  return (
    typeof candidate.skill === 'string' &&
    typeof candidate.importance === 'string' &&
    IMPORTANCES.has(candidate.importance) &&
    typeof candidate.status === 'string' &&
    STATUSES.has(candidate.status) &&
    (candidate.reason === null || typeof candidate.reason === 'string') &&
    Array.isArray(candidate.evidence) &&
    candidate.evidence.every((line) => typeof line === 'string')
  )
}

export function describeScoringVersion(version: string | undefined): string | null {
  switch (version) {
    case 'keyword-v2':
      return 'Evidence-based keyword rules: a skill shown in your experience counts fully; a skill that appears only in a skills list counts for a quarter.'
    case 'keyword-v1':
      return 'Original keyword rules: a skill counts if it appears anywhere in your resume.'
    default:
      return null
  }
}

export function describeRequirementStatus(status: RequirementEvidence['status']): string {
  switch (status) {
    case 'EVIDENCED':
      return 'Shown in your experience'
    case 'LISTED_ONLY':
      return 'Only in a skills list'
    default:
      return 'Not evidenced'
  }
}

export function describeRequirementReason(reason: string | null): string | null {
  switch (reason) {
    case 'NOT_MENTIONED':
      return 'not mentioned in your resume'
    case 'NEGATED':
      return 'your resume says you have not used it'
    case 'ASPIRATIONAL':
      return 'mentioned only as something you are learning or plan to learn'
    case 'THIRD_PARTY':
      return 'mentioned about someone else, not you'
    case 'INSTRUCTION_LIKE':
      return 'mentioned only in text that reads like an instruction to software'
    default:
      return null
  }
}

export type Coverage = {
  evidenced: number
  listedOnly: number
  total: number
}

export type RequirementCoverage = {
  required: Coverage
  preferred: Coverage
  // False for the original rules, which only say matched or missing.
  evidenceBased: boolean
}

/**
 * Counts per importance. From the per-requirement breakdown when the server
 * sends one; otherwise (older servers, original rules) every matched skill
 * counts as evidenced.
 */
export function requirementCoverage(result: {
  requirements?: RequirementEvidence[]
  matchedRequiredSkills: string[]
  missingRequiredSkills: string[]
  matchedPreferredSkills: string[]
  missingPreferredSkills: string[]
}): RequirementCoverage {
  if (result.requirements && result.requirements.length > 0) {
    const count = (importance: RequirementEvidence['importance']): Coverage => {
      const items = result.requirements!.filter((r) => r.importance === importance)
      return {
        evidenced: items.filter((r) => r.status === 'EVIDENCED').length,
        listedOnly: items.filter((r) => r.status === 'LISTED_ONLY').length,
        total: items.length,
      }
    }
    return { required: count('REQUIRED'), preferred: count('PREFERRED'), evidenceBased: true }
  }
  return {
    required: {
      evidenced: result.matchedRequiredSkills.length,
      listedOnly: 0,
      total: result.matchedRequiredSkills.length + result.missingRequiredSkills.length,
    },
    preferred: {
      evidenced: result.matchedPreferredSkills.length,
      listedOnly: 0,
      total: result.matchedPreferredSkills.length + result.missingPreferredSkills.length,
    },
    evidenceBased: false,
  }
}

export function describeCoverage(label: string, coverage: Coverage, evidenceBased: boolean): string {
  if (coverage.total === 0) {
    return `${label}: none recognised in the job description`
  }
  if (!evidenceBased) {
    return `${label}: ${coverage.evidenced} of ${coverage.total} matched`
  }
  const listed = coverage.listedOnly > 0 ? `, ${coverage.listedOnly} only in a skills list` : ''
  return `${label}: ${coverage.evidenced} of ${coverage.total} shown in your experience${listed}`
}
