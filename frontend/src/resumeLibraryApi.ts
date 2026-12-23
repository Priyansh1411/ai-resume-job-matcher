import { extractErrorMessage } from './apiErrors'
import { protectedFetch, UnauthorizedError } from './apiClient'
import { isResumeList } from './resumeLibrary'
import type { ResumeList } from './resumeLibrary'

export class ResumeLibraryError extends Error {}

const NETWORK_ERROR = 'Could not reach the server. Please check your connection and try again.'

export async function listResumes(): Promise<ResumeList> {
  let response: Response
  let data: unknown
  try {
    ;({ response, data } = await protectedFetch('/api/resumes'))
  } catch (err) {
    if (err instanceof UnauthorizedError) {
      throw err
    }
    throw new ResumeLibraryError(NETWORK_ERROR)
  }

  if (!response.ok) {
    throw new ResumeLibraryError(extractErrorMessage(data) ?? 'Could not load your resumes.')
  }
  if (!isResumeList(data)) {
    throw new ResumeLibraryError('Received an unexpected response from the server.')
  }
  return data
}

export async function deleteResume(resumeId: string): Promise<void> {
  let response: Response
  let data: unknown
  try {
    ;({ response, data } = await protectedFetch(`/api/resumes/${encodeURIComponent(resumeId)}`, {
      method: 'DELETE',
    }))
  } catch (err) {
    if (err instanceof UnauthorizedError) {
      throw err
    }
    throw new ResumeLibraryError(NETWORK_ERROR)
  }

  if (response.status === 404) {
    // Missing, already deleted (e.g. in another tab), or never this user's -
    // the API deliberately doesn't say which.
    throw new ResumeLibraryError('This resume no longer exists. It may already have been deleted.')
  }
  if (!response.ok) {
    throw new ResumeLibraryError(extractErrorMessage(data) ?? 'Could not delete the resume.')
  }
}
