import { extractErrorMessage } from './apiErrors'
import { protectedFetch, UnauthorizedError } from './apiClient'
import { isResumeAnalysisResult } from './analysisView'
import type { ResumeAnalysisResult } from './analysisView'

export type { ResumeAnalysisResult } from './analysisView'

export class ResumeAnalysisError extends Error {}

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

  if (!response.ok) {
    throw new ResumeAnalysisError(extractErrorMessage(data) ?? 'Could not generate the AI analysis.')
  }

  if (!isResumeAnalysisResult(data)) {
    throw new ResumeAnalysisError('Received an unexpected response from the server.')
  }

  return data
}
