import { extractErrorMessage } from './apiErrors'
import { protectedFetch, UnauthorizedError } from './apiClient'
import { ResumeUploadError } from './resumeUploadApi'
import type { ResumeUploadResult } from './resumeUploadApi'

/**
 * Public demo only: adds one of the sample resumes to the signed-in account
 * (POST /api/resumes/samples/{id}), the demo's stand-in for an upload. Same
 * result and errors as uploadResume, so the rest of Analyze Match is shared.
 */
export async function addSampleResume(sampleId: string): Promise<ResumeUploadResult> {
  let response: Response
  let data: unknown
  try {
    ;({ response, data } = await protectedFetch(`/api/resumes/samples/${encodeURIComponent(sampleId)}`, {
      method: 'POST',
    }))
  } catch (err) {
    if (err instanceof UnauthorizedError) {
      throw err
    }
    throw new ResumeUploadError('Could not reach the server. Please check your connection and try again.')
  }
  if (!response.ok) {
    throw new ResumeUploadError(extractErrorMessage(data) ?? 'Could not add the sample resume. Please try again.')
  }
  const result = data as Partial<ResumeUploadResult> | null
  if (
    !result ||
    typeof result.id !== 'string' ||
    typeof result.originalFilename !== 'string' ||
    typeof result.contentType !== 'string' ||
    typeof result.fileSizeBytes !== 'number' ||
    typeof result.processingStatus !== 'string'
  ) {
    throw new ResumeUploadError('Received an unexpected response from the server.')
  }
  return result as ResumeUploadResult
}

/**
 * When the signed-in account expires (GET /api/account), as an ISO-8601 UTC
 * instant, or null if it never does or the request fails, an ended session
 * included: the notice is informational, the server enforces expiry, and an
 * ended session is handled by My Resumes, which loads at the same time.
 */
export async function fetchAccountExpiry(): Promise<string | null> {
  try {
    const { response, data } = await protectedFetch('/api/account')
    if (!response.ok || !data || typeof data !== 'object') {
      return null
    }
    const expiresAt = (data as { expiresAt?: unknown }).expiresAt
    return typeof expiresAt === 'string' ? expiresAt : null
  } catch {
    return null
  }
}
