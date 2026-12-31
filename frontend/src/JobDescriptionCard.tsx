import type { ChangeEvent } from 'react'
import type { SampleJobDescription } from './demoConfig'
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
  /**
   * Public demo: only these can be used (the server refuses anything else),
   * so they are offered as a choice and the text can't be edited.
   */
  samples?: SampleJobDescription[]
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
  samples,
}: JobDescriptionCardProps) {
  const isDemo = samples !== undefined
  const showTooShortMessage = !isDemo && isJobDescriptionTooShort(value)
  const selectedSample = samples?.find((sample) => sample.text === value)

  function handleChange(event: ChangeEvent<HTMLTextAreaElement>) {
    onChange(event.target.value)
  }

  function handleSampleChange(event: ChangeEvent<HTMLSelectElement>) {
    onChange(samples?.find((sample) => sample.id === event.target.value)?.text ?? '')
  }

  const describedBy = showTooShortMessage
    ? 'job-description-counter job-description-error'
    : 'job-description-counter'

  return (
    <div className="card">
      <h2>{isDemo ? 'Choose a Job Description' : 'Add Job Description'}</h2>
      {isDemo && (
        <>
          <p className="card__subtitle">This public demo only accepts its sample job descriptions.</p>
          <label className="sample-select__label" htmlFor="job-description-sample">
            Sample job description
          </label>
          <select
            id="job-description-sample"
            className="text-input sample-select"
            value={selectedSample?.id ?? ''}
            onChange={handleSampleChange}
            disabled={busyStep !== null}
          >
            <option value="">Choose one...</option>
            {samples.map((sample) => (
              <option key={sample.id} value={sample.id}>
                {sample.title}
              </option>
            ))}
          </select>
        </>
      )}
      <label className="visually-hidden" htmlFor="job-description">
        Job description
      </label>
      <textarea
        id="job-description"
        className="job-textarea"
        placeholder={
          isDemo
            ? 'Choose a sample job description above.'
            : 'Paste the job description here, including required skills, responsibilities, and qualifications...'
        }
        rows={10}
        maxLength={MAX_JOB_DESCRIPTION_CHARACTERS}
        value={value}
        onChange={handleChange}
        readOnly={isDemo}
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
        {busyStep === 'uploading' && isDemo
          ? 'Adding Sample Resume...'
          : busyStep !== null
            ? BUSY_LABELS[busyStep]
            : 'Analyze Match'}
      </button>
    </div>
  )
}

export default JobDescriptionCard
