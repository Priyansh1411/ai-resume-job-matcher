import type { AiCapabilities } from './aiCapabilities'

type ExternalAiConsentProps = {
  capabilities: AiCapabilities
  checked: boolean
  disabled: boolean
  onChange: (checked: boolean) => void
}

// Opt-in, per session, off by default. Without it everything stays on this
// server: keyword matching only, and no AI analysis.
function ExternalAiConsent({ capabilities, checked, disabled, onChange }: ExternalAiConsentProps) {
  const uses: string[] = []
  if (capabilities.semanticMatchingAvailable) {
    uses.push('semantic matching')
  }
  if (capabilities.aiAnalysisAvailable) {
    uses.push('AI analysis')
  }

  return (
    <div className="ai-consent">
      <label className="ai-consent__label">
        <input
          type="checkbox"
          checked={checked}
          disabled={disabled}
          onChange={(event) => onChange(event.target.checked)}
        />
        <span>Use external AI ({uses.join(' and ')})</span>
      </label>
      <p className="ai-consent__hint">
        Sends your resume text, with email addresses, phone numbers, links and your name removed where
        detected, and the job description to this server&apos;s external AI provider. Leave it unticked to
        keep matching keyword-only on this server.
      </p>
    </div>
  )
}

export default ExternalAiConsent
