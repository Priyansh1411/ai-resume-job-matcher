import type { ChangeEvent } from 'react'
import {
  MAX_JOB_DESCRIPTION_CHARACTERS,
  MIN_JOB_DESCRIPTION_CHARACTERS,
  isJobDescriptionTooShort,
} from './jobDescriptionRules'

type JobDescriptionCardProps = {
  value: string
  onChange: (value: string) => void
  isAnalyzeEnabled: boolean
  /** Which step of a running Analyze Match is in progress, if any. */
  busyStep: 'uploading' | 'profiling' | 'matching' | null
  onAnalyzeClick: () => void
}

const BUSY_LABELS = {
  uploading: 'Uploading Resume...',
  profiling: 'Reading Resume...',
  matching: 'Calculating Match...',
} as const

function JobDescriptionCard({
  value,
  onChange,
  isAnalyzeEnabled,
  busyStep,
  onAnalyzeClick,
}: JobDescriptionCardProps) {
  const showTooShortMessage = isJobDescriptionTooShort(value)

  function handleChange(event: ChangeEvent<HTMLTextAreaElement>) {
    onChange(event.target.value)
  }

  const describedBy = showTooShortMessage
    ? 'job-description-counter job-description-error'
    : 'job-description-counter'

  return (
    <div className="card">
      <h2>Add Job Description</h2>
      <label className="visually-hidden" htmlFor="job-description">
        Job description
      </label>
      <textarea
        id="job-description"
        className="job-textarea"
        placeholder="Paste the job description here, including required skills, responsibilities, and qualifications..."
        rows={10}
        maxLength={MAX_JOB_DESCRIPTION_CHARACTERS}
        value={value}
        onChange={handleChange}
        aria-describedby={describedBy}
      />

      <div className="job-textarea__footer">
        <span id="job-description-counter" className="char-counter">
          {value.length} / {MAX_JOB_DESCRIPTION_CHARACTERS}
        </span>
      </div>

      {showTooShortMessage && (
        <p id="job-description-error" className="form-error" role="alert">
          Please enter at least {MIN_JOB_DESCRIPTION_CHARACTERS} characters.
        </p>
      )}

      <button
        type="button"
        className="btn btn--primary btn--full"
        disabled={!isAnalyzeEnabled || busyStep !== null}
        aria-busy={busyStep !== null}
        onClick={onAnalyzeClick}
      >
        {busyStep !== null ? BUSY_LABELS[busyStep] : 'Analyze Match'}
      </button>
    </div>
  )
}

export default JobDescriptionCard
