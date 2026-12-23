// The grounded AI analysis as the candidate sees it: which parts the server
// checked against the resume, which come from the keyword rules rather than
// the AI, and what was removed. Pure functions, testable without a browser.

export type EvidencedStrength = { point: string; evidence: string }
export type PrioritizedSuggestion = { priority: number; text: string }
export type MissingRequirement = { skill: string; importance: string; reason: string | null }
export type RemovedItem = { section: string; reason: string }

export type ResumeAnalysisResult = {
  strengths: string[]
  gaps: string[]
  suggestions: string[]
  notice?: string | null
  // Added in Batch 4; absent from older servers.
  summary?: string | null
  evidencedStrengths?: EvidencedStrength[]
  prioritizedSuggestions?: PrioritizedSuggestion[]
  limitations?: string[]
  missingRequirements?: MissingRequirement[]
  removedItems?: RemovedItem[]
  scoringVersion?: string | null
  generatedBy?: string
}

const isString = (value: unknown): value is string => typeof value === 'string'
const isStringList = (value: unknown): value is string[] => Array.isArray(value) && value.every(isString)

function isListOf<T>(value: unknown, item: (entry: Record<string, unknown>) => boolean): value is T[] {
  return (
    Array.isArray(value) &&
    value.every((entry) => !!entry && typeof entry === 'object' && item(entry as Record<string, unknown>))
  )
}

const optional = (value: unknown, check: (v: unknown) => boolean) => value === undefined || check(value)

export function isResumeAnalysisResult(value: unknown): value is ResumeAnalysisResult {
  if (!value || typeof value !== 'object') {
    return false
  }
  const c = value as Record<string, unknown>
  return (
    isStringList(c.strengths) &&
    isStringList(c.gaps) &&
    isStringList(c.suggestions) &&
    optional(c.summary, (v) => v === null || isString(v)) &&
    optional(c.evidencedStrengths, (v) =>
      isListOf<EvidencedStrength>(v, (e) => isString(e.point) && isString(e.evidence)),
    ) &&
    optional(c.prioritizedSuggestions, (v) =>
      isListOf<PrioritizedSuggestion>(
        v,
        (e) => Number.isInteger(e.priority) && (e.priority as number) >= 1 && (e.priority as number) <= 3 && isString(e.text),
      ),
    ) &&
    optional(c.limitations, isStringList) &&
    optional(c.missingRequirements, (v) =>
      isListOf<MissingRequirement>(
        v,
        (e) => isString(e.skill) && isString(e.importance) && (e.reason === null || isString(e.reason)),
      ),
    ) &&
    optional(c.removedItems, (v) => isListOf<RemovedItem>(v, (e) => isString(e.section) && isString(e.reason)))
  )
}

/** Quoted strengths when the server checks them; older servers send only text. */
export function strengthsToShow(result: ResumeAnalysisResult): { point: string; evidence: string | null }[] {
  if (result.evidencedStrengths !== undefined) {
    return result.evidencedStrengths.map((s) => ({ point: s.point, evidence: s.evidence }))
  }
  return result.strengths.map((point) => ({ point, evidence: null }))
}

export function suggestionsToShow(result: ResumeAnalysisResult): { priority: number | null; text: string }[] {
  if (result.prioritizedSuggestions !== undefined) {
    return [...result.prioritizedSuggestions]
      .sort((a, b) => a.priority - b.priority)
      .map((s) => ({ priority: s.priority, text: s.text }))
  }
  return result.suggestions.map((text) => ({ priority: null, text }))
}

export function describePriority(priority: number | null): string | null {
  switch (priority) {
    case 1:
      return 'High priority'
    case 2:
      return 'Medium priority'
    case 3:
      return 'Lower priority'
    default:
      return null
  }
}

const REMOVAL_REASONS: Record<string, string> = {
  EVIDENCE_NOT_IN_RESUME: 'quoted text that is not in your resume',
  SKILL_NOT_SUPPORTED: 'named a skill your resume does not support',
  SKILL_ONLY_LISTED: 'treated a skill your resume only lists as experience',
  EVIDENCE_TOO_WEAK: 'quoted too little of your resume to show anything',
  CONTRADICTS_RESUME: 'contradicted your resume',
  SUGGESTS_UNSUPPORTED_CLAIM: 'suggested claiming something your resume does not show',
  SCORE_OR_RANKING: 'gave a score or ranking (the keyword score is the only score)',
  HIRING_DECISION: 'made or predicted a hiring decision',
  PERSONAL_ATTRIBUTE: 'referred to personal attributes',
  INSTRUCTION_LIKE: 'read like instructions',
}

/** The server's section for the whole reply, when it was withheld. */
export const WHOLE_REPLY = 'analysis'

/**
 * Whether the server withheld the AI's whole reply, because it appeared to
 * follow instructions found in the documents. The server's notice says so.
 */
export function isWithheld(result: ResumeAnalysisResult): boolean {
  return !!result.removedItems?.some((item) => item.section === WHOLE_REPLY)
}

/** One sentence on what the server removed from the AI's reply, or null. */
export function describeRemovals(removed: RemovedItem[] | undefined): string | null {
  // A withheld reply is explained by the server's notice, not counted as items.
  removed = removed?.filter((item) => item.section !== WHOLE_REPLY)
  if (!removed || removed.length === 0) {
    return null
  }
  const reasons = [...new Set(removed.map((item) => REMOVAL_REASONS[item.reason] ?? 'failed a check'))]
  const count = removed.length === 1 ? '1 item' : `${removed.length} items`
  return `${count} from the AI ${removed.length === 1 ? 'was' : 'were'} removed because ${
    removed.length === 1 ? 'it' : 'they'
  } ${reasons.join('; ')}.`
}

/**
 * What an empty AI section says. A section emptied by the server's checks
 * must not read as if the AI found nothing.
 */
export function emptySectionMessage(section: string, removed: RemovedItem[] | undefined, none: string): string {
  if (removed?.some((item) => item.section === WHOLE_REPLY)) {
    return 'Not shown: the AI reply was withheld (see the note above)'
  }
  return removed?.some((item) => item.section === section) ? 'None left after the checks described above' : none
}

export function describeMissingReason(reason: string | null): string {
  switch (reason) {
    case 'NEGATED':
      return 'your resume says you have not used it'
    case 'ASPIRATIONAL':
      return 'mentioned only as a goal'
    case 'THIRD_PARTY':
      return 'mentioned about someone else'
    case 'INSTRUCTION_LIKE':
      return 'only in instruction-like text'
    case 'NOT_MENTIONED':
      return 'not mentioned'
    default:
      return 'not matched'
  }
}
