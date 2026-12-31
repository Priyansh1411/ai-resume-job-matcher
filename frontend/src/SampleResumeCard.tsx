import type { SampleResume } from './demoConfig'

type SampleResumeCardProps = {
  samples: SampleResume[]
  selectedId: string | null
  disabled: boolean
  onSelected: (sampleId: string | null) => void
}

// The public demo's replacement for the upload card: the server refuses
// uploads in the demo, so only its synthetic sample resumes can be chosen.
function SampleResumeCard({ samples, selectedId, disabled, onSelected }: SampleResumeCardProps) {
  return (
    <div className="card">
      <h2>Choose a Sample Resume</h2>
      <p className="card__subtitle">
        Uploads are turned off in this public demo. Each sample is a made-up person.
      </p>
      <fieldset className="sample-list" disabled={disabled}>
        <legend className="visually-hidden">Sample resumes</legend>
        {samples.map((sample) => (
          <label key={sample.id} className="sample-option">
            <input
              type="radio"
              name="sample-resume"
              value={sample.id}
              checked={selectedId === sample.id}
              onChange={() => onSelected(sample.id)}
            />
            <span>{sample.title}</span>
          </label>
        ))}
      </fieldset>
    </div>
  )
}

export default SampleResumeCard
