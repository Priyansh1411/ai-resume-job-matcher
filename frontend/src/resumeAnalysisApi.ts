import { extractErrorMessage } from './apiErrors'
import { protectedFetch, UnauthorizedError } from './apiClient'
import { isResumeAnalysisResult } from './analysisView'
import type { ResumeAnalysisResult } from './analysisView'

export type { ResumeAnalysisResult } from './analysisView'

export class ResumeAnalysisError extends Error {
  /** The resume no longer exists (for example deleted in another tab), so retrying cannot help. */
  readonly resumeGone: boolean

  constructor(message: string, resumeGone = false) {
    super(message)
    this.resumeGone = resumeGone
  }
}

export async function fetchResumeAnalysis(
  resumeId: string,
  jobDescription: string,
  externalAiConsent: boolean,
): Promise<ResumeAnalysisResult> {
  let response: Response
  let data: unknown
  try {
    ;({ response, data } = await protectedFetch(`/api/resumes/${encodeURIComponent(resumeId)}/analysis`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ jobDescription, externalAiConsent }),
    }))
  } catch (err) {
    if (err instanceof UnauthorizedError) {
      throw err
    }
    throw new ResumeAnalysisError('Could not reach the server. Please check your connection and try again.')
  }

  if (response.status === 404) {
    // Missing, already deleted (e.g. in another tab), or never this user's -
    // the API deliberately doesn't say which.
    throw new ResumeAnalysisError('This resume no longer exists. It may have been deleted, for example in another tab.', true)
  }
  if (!response.ok) {
    throw new ResumeAnalysisError(extractErrorMessage(data) ?? 'Could not generate the AI analysis.')
  }

  if (!isResumeAnalysisResult(data)) {
    throw new ResumeAnalysisError('Received an unexpected response from the server.')
  }

  return data
}
