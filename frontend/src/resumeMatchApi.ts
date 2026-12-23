import { extractErrorMessage } from './apiErrors'
import { protectedFetch, UnauthorizedError } from './apiClient'
import { isRequirementEvidence } from './matchExplanation'
import type { RequirementEvidence } from './matchExplanation'

export type ResumeMatchResult = {
  matchScorePercentage: number
  matchedSkills: string[]
  missingSkills: string[]
  matchedRequiredSkills: string[]
  missingRequiredSkills: string[]
  matchedPreferredSkills: string[]
  missingPreferredSkills: string[]
  // Added in Batch 4; absent from older servers.
  matchingMode?: string
  notice?: string | null
  scoringVersion?: string
  requirements?: RequirementEvidence[]
  semanticSimilarityPercentage?: number | null
}

export class ResumeMatchError extends Error {}

function isResumeMatchResult(value: unknown): value is ResumeMatchResult {
  if (!value || typeof value !== 'object') {
    return false
  }
  const candidate = value as Record<string, unknown>
  return (
    typeof candidate.matchScorePercentage === 'number' &&
    Array.isArray(candidate.matchedSkills) &&
    Array.isArray(candidate.missingSkills) &&
    Array.isArray(candidate.matchedRequiredSkills) &&
    Array.isArray(candidate.missingRequiredSkills) &&
    Array.isArray(candidate.matchedPreferredSkills) &&
    Array.isArray(candidate.missingPreferredSkills) &&
    (candidate.requirements === undefined ||
      (Array.isArray(candidate.requirements) && candidate.requirements.every(isRequirementEvidence))) &&
    (candidate.semanticSimilarityPercentage === undefined ||
      candidate.semanticSimilarityPercentage === null ||
      typeof candidate.semanticSimilarityPercentage === 'number')
  )
}

export async function fetchResumeMatch(
  resumeId: string,
  jobDescription: string,
  useExternalAi = false,
): Promise<ResumeMatchResult> {
  let response: Response
  let data: unknown
  try {
    ;({ response, data } = await protectedFetch(`/api/resumes/${encodeURIComponent(resumeId)}/match`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ jobDescription, useExternalAi }),
    }))
  } catch (err) {
    if (err instanceof UnauthorizedError) {
      throw err
    }
    throw new ResumeMatchError('Could not reach the server. Please check your connection and try again.')
  }

  if (!response.ok) {
    throw new ResumeMatchError(extractErrorMessage(data) ?? 'Could not calculate the match score.')
  }

  if (!isResumeMatchResult(data)) {
    throw new ResumeMatchError('Received an unexpected response from the server.')
  }

  return data
}
