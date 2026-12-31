// When the AI analysis may be requested, and what the button says. Pure, so
// the rules that keep it consent-gated, current and single-flight are
// testable without a browser; App.tsx renders exactly what this returns.

export type RequestStatus = 'idle' | 'loading' | 'success' | 'error'

export type AnalysisGateInput = {
  /** The upload the match on screen belongs to, if any. */
  hasUpload: boolean
  matchStatus: RequestStatus
  /** The job description the match on screen was computed for. */
  matchedJobDescription: string | null
  /** What is in the job description box now. */
  jobDescription: string
  analysisStatus: RequestStatus
  /** The "Use external AI" consent box. */
  useExternalAi: boolean
  /** The analysed resume was deleted (here or in another tab). */
  analyzedResumeGone: boolean
  /** Upload, profile or match still running. */
  busy: boolean
}

export type AnalysisHint = 'consent' | 'stale' | 'gone' | null

export type AnalysisGate = {
  enabled: boolean
  /** Why it is disabled, when the user can do something about it. */
  hint: AnalysisHint
  label: string
}

/** The match on screen no longer describes the job description in the box. */
export function resultsAreStale(input: Pick<AnalysisGateInput, 'matchStatus' | 'matchedJobDescription' | 'jobDescription'>): boolean {
  return (
    input.matchStatus === 'success' &&
    input.matchedJobDescription !== null &&
    input.jobDescription !== input.matchedJobDescription
  )
}

export function analysisGate(input: AnalysisGateInput): AnalysisGate {
  const stale = resultsAreStale(input)
  const hint: AnalysisHint = !input.useExternalAi ? 'consent' : stale ? 'stale' : input.analyzedResumeGone ? 'gone' : null
  const enabled =
    input.hasUpload &&
    input.matchStatus === 'success' &&
    input.matchedJobDescription !== null &&
    input.analysisStatus !== 'loading' &&
    !input.busy &&
    hint === null
  const label =
    input.analysisStatus === 'loading'
      ? 'Generating AI Analysis...'
      : input.analysisStatus === 'error' && !input.analyzedResumeGone
        ? 'Retry AI Analysis'
        : 'Generate AI Analysis'
  return { enabled, hint, label }
}

/** Results on screen are dropped when the resume they describe is deleted. */
export function resultsSurviveDeletion(shownResumeId: string | null | undefined, deletedResumeId: string): boolean {
  return shownResumeId !== deletedResumeId
}

/**
 * The inputs a new session starts with. Logging out (or a rejected session)
 * returns to these, so nothing of one account, the selected file, the job
 * description or the consent, carries over to whoever logs in next.
 */
export const CLEARED_INPUTS = Object.freeze({
  resumeFile: null,
  // Public demo: the chosen sample resume, cleared like a selected file.
  sampleResumeId: null,
  jobDescription: '',
  useExternalAi: false,
})
