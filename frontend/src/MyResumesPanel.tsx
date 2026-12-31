import { useEffect, useRef, useState } from 'react'
import { UnauthorizedError } from './apiClient'
import { createInFlightGuard } from './inFlightGuard'
import {
  describeProcessingStatus,
  describeTruncation,
  formatFileSize,
  formatUploadedAt,
  withoutResume,
} from './resumeLibrary'
import type { ResumeList, ResumeListItem } from './resumeLibrary'
import { deleteResume, listResumes, ResumeLibraryError } from './resumeLibraryApi'

type MyResumesPanelProps = {
  /** Changes whenever the list may have changed elsewhere (e.g. after an upload). */
  refreshKey: number
  /** True while an analysis is running, so its resume can't be deleted mid-way. */
  actionsDisabled: boolean
  onUnauthorized: () => void
  onDeleted: (resumeId: string) => void
  /** Public demo: resumes are samples, and go when the account expires. */
  isDemo?: boolean
}

type Notice = { kind: 'success' | 'error'; text: string } | null

function MyResumesPanel({ refreshKey, actionsDisabled, onUnauthorized, onDeleted, isDemo = false }: MyResumesPanelProps) {
  const [list, setList] = useState<ResumeList | null>(null)
  const [reloadCount, setReloadCount] = useState(0)
  // Which request the shown list / error belongs to. Loading is derived from
  // it - "the latest request hasn't answered yet" - rather than set from the
  // effect, so an effect run never triggers an extra render by itself.
  const requestKey = `${refreshKey}:${reloadCount}`
  const [answered, setAnswered] = useState<{ key: string; error: string | null } | null>(null)
  const isLoading = answered?.key !== requestKey
  const loadError = isLoading ? null : (answered?.error ?? null)
  const [confirmingId, setConfirmingId] = useState<string | null>(null)
  const [deletingId, setDeletingId] = useState<string | null>(null)
  const [notice, setNotice] = useState<Notice>(null)
  const [deleteGuard] = useState(createInFlightGuard)

  // The parent's callbacks change identity on every render; reading them
  // through refs keeps them out of the load effect's dependencies, which would
  // otherwise reload the list on every render of the page.
  const onUnauthorizedRef = useRef(onUnauthorized)
  const onDeletedRef = useRef(onDeleted)
  useEffect(() => {
    onUnauthorizedRef.current = onUnauthorized
    onDeletedRef.current = onDeleted
  })

  useEffect(() => {
    let cancelled = false
    listResumes()
      .then((result) => {
        if (!cancelled) {
          setList(result)
          setAnswered({ key: requestKey, error: null })
        }
      })
      .catch((err: unknown) => {
        if (cancelled) {
          return
        }
        if (err instanceof UnauthorizedError) {
          onUnauthorizedRef.current()
          return
        }
        setAnswered({
          key: requestKey,
          error: err instanceof ResumeLibraryError ? err.message : 'Could not load your resumes.',
        })
      })
    return () => {
      cancelled = true
    }
  }, [requestKey])

  async function handleConfirmDelete(resume: ResumeListItem) {
    const token = deleteGuard.tryStart()
    if (token === null) {
      return
    }
    setDeletingId(resume.id)
    setNotice(null)
    try {
      await deleteResume(resume.id)
      setList((current) => (current ? withoutResume(current, resume.id) : current))
      setNotice({ kind: 'success', text: `Deleted "${resume.originalFilename}".` })
      onDeletedRef.current(resume.id)
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        onUnauthorizedRef.current()
        return
      }
      setNotice({
        kind: 'error',
        text: err instanceof ResumeLibraryError ? err.message : 'Could not delete the resume.',
      })
      // The list may be out of date (e.g. already deleted in another tab).
      setReloadCount((count) => count + 1)
    } finally {
      deleteGuard.finish(token)
      setDeletingId(null)
      setConfirmingId(null)
    }
  }

  const truncation = list ? describeTruncation(list) : null

  return (
    <section className="library" aria-labelledby="library-title" aria-busy={isLoading}>
      <div className="library__header">
        <h2 id="library-title" className="library__title">
          My Resumes
        </h2>
        <button
          type="button"
          className="btn btn--secondary"
          onClick={() => setReloadCount((count) => count + 1)}
          disabled={isLoading}
        >
          {isLoading && list ? 'Refreshing...' : 'Refresh'}
        </button>
      </div>

      {notice && (
        <p
          className={`library__notice library__notice--${notice.kind}`}
          role={notice.kind === 'error' ? 'alert' : 'status'}
        >
          {notice.text}
        </p>
      )}

      {list === null && isLoading && (
        <p className="library__empty" role="status">
          Loading your resumes...
        </p>
      )}

      {loadError && (
        <div className="library__notice library__notice--error" role="alert">
          <p>{loadError}</p>
          <button
            type="button"
            className="btn btn--secondary"
            onClick={() => setReloadCount((count) => count + 1)}
            disabled={isLoading}
          >
            Try Again
          </button>
        </div>
      )}

      {list && list.resumes.length === 0 && !loadError && (
        <p className="library__empty">
          {isDemo
            ? 'You have no saved resumes. A sample resume you add with Analyze Match is kept here until you ' +
              'delete it or the account is deleted.'
            : 'You have no saved resumes. A resume you upload with Analyze Match is kept here until you delete it.'}
        </p>
      )}

      {list && list.resumes.length > 0 && (
        <ul className="library__list">
          {list.resumes.map((resume) => (
            <li key={resume.id} className="library__item">
              <div className="library__meta">
                <span className="library__filename">{resume.originalFilename}</span>
                <span className="library__details">
                  {formatUploadedAt(resume.uploadedAt)} · {formatFileSize(resume.fileSizeBytes)} ·{' '}
                  {describeProcessingStatus(resume.processingStatus)}
                </span>
              </div>
              {confirmingId === resume.id ? (
                <div
                  className="library__confirm"
                  role="group"
                  aria-label={`Confirm deleting ${resume.originalFilename}`}
                >
                  <span className="library__confirm-text">
                    Delete permanently? Its extracted text, profile and skills are removed. This
                    can&apos;t be undone.
                  </span>
                  <button
                    type="button"
                    className="btn btn--danger"
                    onClick={() => handleConfirmDelete(resume)}
                    disabled={deletingId !== null}
                    aria-busy={deletingId === resume.id}
                  >
                    {deletingId === resume.id ? 'Deleting...' : 'Yes, Delete'}
                  </button>
                  <button
                    type="button"
                    className="btn btn--secondary"
                    onClick={() => setConfirmingId(null)}
                    disabled={deletingId !== null}
                  >
                    Cancel
                  </button>
                </div>
              ) : (
                <button
                  type="button"
                  className="btn btn--secondary"
                  onClick={() => {
                    setConfirmingId(resume.id)
                    setNotice(null)
                  }}
                  disabled={actionsDisabled || deletingId !== null}
                  aria-label={`Delete ${resume.originalFilename}`}
                >
                  Delete
                </button>
              )}
            </li>
          ))}
        </ul>
      )}

      {truncation && <p className="library__truncation">{truncation}</p>}
    </section>
  )
}

export default MyResumesPanel
