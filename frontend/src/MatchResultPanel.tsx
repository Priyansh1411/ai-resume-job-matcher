import type { ResumeMatchResult } from './resumeMatchApi'
import { describeMatchingMode } from './aiCapabilities'
import {
  NOT_EVIDENCED_CAVEAT,
  SCORE_INTERPRETATION,
  SIMILARITY_INTERPRETATION,
  describeCoverage,
  describeRequirementReason,
  describeRequirementStatus,
  describeScoringVersion,
  requirementCoverage,
} from './matchExplanation'
import type { RequirementEvidence } from './matchExplanation'

type MatchResultPanelProps = {
  status: 'loading' | 'success' | 'error'
  result: ResumeMatchResult | null
  errorMessage: string | null
  // The job description was edited after this result was calculated.
  stale?: boolean
}

function RequirementList({ requirements }: { requirements: RequirementEvidence[] }) {
  return (
    <ul className="requirement-list">
      {requirements.map((requirement) => {
        const reason = describeRequirementReason(requirement.status === 'EVIDENCED' ? null : requirement.reason)
        return (
          <li
            className={`requirement requirement--${requirement.status.toLowerCase().replace('_', '-')}`}
            key={`${requirement.importance}:${requirement.skill}`}
          >
            <span className="requirement__skill">{requirement.skill}</span>{' '}
            <span className="requirement__importance">
              {requirement.importance === 'REQUIRED' ? 'Required' : 'Preferred'}
            </span>
            <span className="requirement__status">
              {describeRequirementStatus(requirement.status)}
              {reason && requirement.status === 'NOT_EVIDENCED' ? ` - ${reason}` : ''}
            </span>
            {requirement.evidence.length > 0 && (
              <ul className="requirement__evidence" aria-label={`From your resume, about ${requirement.skill}`}>
                {requirement.evidence.map((line) => (
                  <li key={line}>
                    <q>{line}</q>
                  </li>
                ))}
              </ul>
            )}
          </li>
        )
      })}
    </ul>
  )
}

type SkillChipListProps = {
  skills: string[]
  missing?: boolean
  emptyMessage: string
}

function SkillChipList({ skills, missing, emptyMessage }: SkillChipListProps) {
  if (skills.length === 0) {
    return <span className="dropzone__hint">{emptyMessage}</span>
  }

  return (
    <div className="skill-chip-list">
      {skills.map((skill) => (
        <span className={missing ? 'skill-chip skill-chip--missing' : 'skill-chip'} key={skill}>
          {skill}
        </span>
      ))}
    </div>
  )
}

function MatchResultPanel({ status, result, errorMessage, stale = false }: MatchResultPanelProps) {
  if (status === 'loading') {
    return (
      <div className="status-panel" role="status">
        <p className="status-panel__title">Calculating match score...</p>
      </div>
    )
  }

  if (status === 'success' && result) {
    const coverage = requirementCoverage(result)
    const rules = describeScoringVersion(result.scoringVersion)
    const similarity = result.semanticSimilarityPercentage
    return (
      <div className="status-panel status-panel--success" role="status">
        <p className="status-panel__title">Match Results</p>
        {stale && (
          <p className="match-notice match-notice--stale" role="note">
            You have changed the job description since this result. Run Analyze Match again to update it.
          </p>
        )}
        <p className="match-score">{result.matchScorePercentage}% skill coverage</p>
        <p className="match-interpretation">{SCORE_INTERPRETATION}</p>
        <p className="match-mode">{describeMatchingMode(result.matchingMode)}</p>
        {rules && <p className="match-mode">{rules}</p>}
        {result.notice && (
          <p className="match-notice" role="note">
            {result.notice}
          </p>
        )}
        <ul className="match-coverage">
          <li>{describeCoverage('Required skills', coverage.required, coverage.evidenceBased)}</li>
          <li>{describeCoverage('Preferred skills', coverage.preferred, coverage.evidenceBased)}</li>
        </ul>
        {typeof similarity === 'number' && (
          <div className="match-similarity">
            <p className="match-similarity__value">Semantic similarity: {similarity}% (uncalibrated)</p>
            <p className="match-interpretation">{SIMILARITY_INTERPRETATION}</p>
          </div>
        )}

        <div className="match-skill-section">
          <h3 className="match-skill-section__title">Required Skills</h3>

          <div className="match-skill-group">
            <p className="match-skill-group__label">Matched</p>
            <SkillChipList
              skills={result.matchedRequiredSkills}
              emptyMessage="No required skills matched"
            />
          </div>

          <div className="match-skill-group">
            <p className="match-skill-group__label">Missing</p>
            <SkillChipList
              skills={result.missingRequiredSkills}
              missing
              emptyMessage="No required skills missing"
            />
          </div>
        </div>

        <div className="match-skill-section">
          <h3 className="match-skill-section__title">Preferred Skills</h3>

          <div className="match-skill-group">
            <p className="match-skill-group__label">Matched</p>
            <SkillChipList
              skills={result.matchedPreferredSkills}
              emptyMessage="No preferred skills matched"
            />
          </div>

          <div className="match-skill-group">
            <p className="match-skill-group__label">Missing</p>
            <SkillChipList
              skills={result.missingPreferredSkills}
              missing
              emptyMessage="No preferred skills missing"
            />
          </div>
        </div>

        {result.requirements && result.requirements.length > 0 && (
          <div className="match-skill-section">
            <h3 className="match-skill-section__title">How your resume supports each skill</h3>
            <p className="dropzone__hint">{NOT_EVIDENCED_CAVEAT}</p>
            <RequirementList requirements={result.requirements} />
          </div>
        )}
      </div>
    )
  }

  return (
    <div className="status-panel status-panel--error" role="alert">
      <p className="status-panel__title">Could not calculate match</p>
      <p>{errorMessage ?? 'Something went wrong. Please try again.'}</p>
    </div>
  )
}

export default MatchResultPanel
