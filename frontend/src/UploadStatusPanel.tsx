import { formatFileSizeInMb } from './formatFileSize'
import type { ResumeUploadResult } from './resumeUploadApi'

type UploadStatusPanelProps = {
  status: 'success' | 'error'
  result: ResumeUploadResult | null
  errorMessage: string | null
  /** Public demo: the resume is a sample added to the account, not an upload. */
  isSample?: boolean
}

function UploadStatusPanel({ status, result, errorMessage, isSample = false }: UploadStatusPanelProps) {
  if (status === 'success' && result) {
    return (
      <div className="status-panel status-panel--success" role="status">
        <p className="status-panel__title">{isSample ? 'Sample resume added' : 'Resume uploaded successfully'}</p>
        <dl className="status-panel__details">
          <div className="status-panel__row">
            <dt>Generated ID</dt>
            <dd>{result.id}</dd>
          </div>
          <div className="status-panel__row">
            <dt>Original filename</dt>
            <dd>{result.originalFilename}</dd>
          </div>
          <div className="status-panel__row">
            <dt>File size</dt>
            <dd>{formatFileSizeInMb(result.fileSizeBytes)}</dd>
          </div>
          <div className="status-panel__row">
            <dt>Processing status</dt>
            <dd>{result.processingStatus}</dd>
          </div>
        </dl>
      </div>
    )
  }

  return (
    <div className="status-panel status-panel--error" role="alert">
      <p className="status-panel__title">{isSample ? 'Could not add the sample resume' : 'Upload failed'}</p>
      <p>{errorMessage ?? 'Something went wrong. Please try again.'}</p>
    </div>
  )
}

export default UploadStatusPanel
