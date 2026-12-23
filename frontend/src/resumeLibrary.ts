// Pure helpers for the "My Resumes" list, kept free of browser APIs so they
// can be unit tested with node --test.

export type ResumeListItem = {
  id: string
  originalFilename: string
  contentType: string
  fileSizeBytes: number
  processingStatus: string
  uploadedAt: string | null
}

export type ResumeList = {
  resumes: ResumeListItem[]
  totalCount: number
  limit: number
}

function isResumeListItem(value: unknown): value is ResumeListItem {
  if (!value || typeof value !== 'object') {
    return false
  }
  const candidate = value as Record<string, unknown>
  return (
    typeof candidate.id === 'string' &&
    typeof candidate.originalFilename === 'string' &&
    typeof candidate.contentType === 'string' &&
    typeof candidate.fileSizeBytes === 'number' &&
    typeof candidate.processingStatus === 'string' &&
    (candidate.uploadedAt === null || typeof candidate.uploadedAt === 'string')
  )
}

export function isResumeList(value: unknown): value is ResumeList {
  if (!value || typeof value !== 'object') {
    return false
  }
  const candidate = value as Record<string, unknown>
  return (
    Array.isArray(candidate.resumes) &&
    candidate.resumes.every(isResumeListItem) &&
    typeof candidate.totalCount === 'number' &&
    typeof candidate.limit === 'number'
  )
}

/** The list after one resume is gone, with the total kept consistent. */
export function withoutResume(list: ResumeList, resumeId: string): ResumeList {
  const resumes = list.resumes.filter((resume) => resume.id !== resumeId)
  const removed = list.resumes.length - resumes.length
  return { ...list, resumes, totalCount: Math.max(0, list.totalCount - removed) }
}

/** "Showing 100 of 130" when the list is capped, otherwise null. */
export function describeTruncation(list: ResumeList): string | null {
  return list.totalCount > list.resumes.length
    ? `Showing the newest ${list.resumes.length} of ${list.totalCount} resumes.`
    : null
}

export function formatUploadedAt(uploadedAt: string | null): string {
  if (!uploadedAt) {
    return 'Unknown date'
  }
  const date = new Date(uploadedAt)
  return Number.isNaN(date.getTime())
    ? 'Unknown date'
    : date.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })
}

export function describeProcessingStatus(status: string): string {
  switch (status) {
    case 'COMPLETED':
      return 'Text extracted'
    case 'FAILED':
      return 'Text could not be read'
    default:
      return 'Processing'
  }
}

export function formatFileSize(bytes: number): string {
  if (bytes < 1024 * 1024) {
    return `${Math.max(1, Math.round(bytes / 1024))} KB`
  }
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}
