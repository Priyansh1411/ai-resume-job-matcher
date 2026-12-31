import { useEffect, useState } from 'react'
import ResumeUploadCard from './ResumeUploadCard'
import SampleResumeCard from './SampleResumeCard'
import DemoNotice from './DemoNotice'
import { NOT_A_DEMO, describeExpiry, fetchDemoConfig } from './demoConfig'
import { addSampleResume, fetchAccountExpiry } from './demoApi'
import JobDescriptionCard from './JobDescriptionCard'
import { isJobDescriptionValid as isValidJobDescription } from './jobDescriptionRules'
import { createInFlightGuard } from './inFlightGuard'
import { analysisGate, CLEARED_INPUTS, resultsAreStale as isStale, resultsSurviveDeletion } from './analysisGate'
import UploadStatusPanel from './UploadStatusPanel'
import ResumeProfilePanel from './ResumeProfilePanel'
import MatchResultPanel from './MatchResultPanel'
import { ResumeUploadError, uploadResume } from './resumeUploadApi'
import type { ResumeUploadResult } from './resumeUploadApi'
import { ResumeProfileError, fetchResumeProfile } from './resumeProfileApi'
import type { ResumeProfileResult } from './resumeProfileApi'
import { ResumeMatchError, fetchResumeMatch } from './resumeMatchApi'
import type { ResumeMatchResult } from './resumeMatchApi'
import AiAnalysisPanel from './AiAnalysisPanel'
import MyResumesPanel from './MyResumesPanel'
import DeleteAccountPanel from './DeleteAccountPanel'
import PrivacyNotice from './PrivacyNotice'
import ExternalAiConsent from './ExternalAiConsent'
import { NO_AI_CAPABILITIES, anyExternalAi, fetchAiCapabilities } from './aiCapabilities'
import { ResumeAnalysisError, fetchResumeAnalysis } from './resumeAnalysisApi'
import type { ResumeAnalysisResult } from './resumeAnalysisApi'
import { UnauthorizedError } from './apiClient'
import { useAuth } from './useAuth'
import AuthCard from './AuthCard'
import './App.css'

type UploadStatus = 'idle' | 'uploading' | 'success' | 'error'
type ProfileStatus = 'idle' | 'loading' | 'success' | 'error'
type MatchStatus = 'idle' | 'loading' | 'success' | 'error'
type AnalysisStatus = 'idle' | 'loading' | 'success' | 'error'
// What Analyze Match stores: an uploaded file, or in the public demo a sample.
type ResumeSource = { kind: 'file'; file: File } | { kind: 'sample'; sampleId: string }

function App() {
  const auth = useAuth()
  const [resumeFile, setResumeFile] = useState<File | null>(null)
  const [sampleResumeId, setSampleResumeId] = useState<string | null>(null)
  // Public demo or not (GET /api/demo); the server enforces it either way.
  const [demo, setDemo] = useState(NOT_A_DEMO)
  const [accountExpiry, setAccountExpiry] = useState<string | null>(null)
  const [jobDescription, setJobDescription] = useState('')
  const [uploadStatus, setUploadStatus] = useState<UploadStatus>('idle')
  const [uploadResult, setUploadResult] = useState<ResumeUploadResult | null>(null)
  const [uploadErrorMessage, setUploadErrorMessage] = useState<string | null>(null)
  const [profileStatus, setProfileStatus] = useState<ProfileStatus>('idle')
  const [profileResult, setProfileResult] = useState<ResumeProfileResult | null>(null)
  const [profileErrorMessage, setProfileErrorMessage] = useState<string | null>(null)
  const [matchStatus, setMatchStatus] = useState<MatchStatus>('idle')
  const [matchResult, setMatchResult] = useState<ResumeMatchResult | null>(null)
  const [matchErrorMessage, setMatchErrorMessage] = useState<string | null>(null)
  // The job description the current match result was calculated for: the
  // AI analysis uses this one, and an edit since then makes both stale.
  const [matchedJobDescription, setMatchedJobDescription] = useState<string | null>(null)
  const [analysisStatus, setAnalysisStatus] = useState<AnalysisStatus>('idle')
  const [analysisResult, setAnalysisResult] = useState<ResumeAnalysisResult | null>(null)
  const [analysisErrorMessage, setAnalysisErrorMessage] = useState<string | null>(null)
  // Stable for the component's lifetime (lazy initial state, never set).
  // Bumped after each upload so My Resumes picks up the new resume.
  const [libraryRefreshKey, setLibraryRefreshKey] = useState(0)
  const [analyzedResumeGone, setAnalyzedResumeGone] = useState(false)
  const [analyzeGuard] = useState(createInFlightGuard)
  const [analysisGuard] = useState(createInFlightGuard)
  const [aiCapabilities, setAiCapabilities] = useState(NO_AI_CAPABILITIES)
  // Explicit, per-session opt-in to sending text to the external AI provider.
  const [useExternalAi, setUseExternalAi] = useState(false)

  useEffect(() => {
    let active = true
    void fetchAiCapabilities().then((capabilities) => {
      if (active) {
        setAiCapabilities(capabilities)
      }
    })
    void fetchDemoConfig().then((config) => {
      if (active) {
        setDemo(config)
      }
    })
    return () => {
      active = false
    }
  }, [])

  // In the demo, when the signed-in account will be deleted.
  useEffect(() => {
    if (!auth.isAuthenticated || !demo.enabled) {
      return
    }
    let active = true
    void fetchAccountExpiry().then((expiresAt) => {
      if (active) {
        setAccountExpiry(expiresAt)
      }
    })
    return () => {
      active = false
    }
  }, [auth.isAuthenticated, demo.enabled])

  const isResumeValid = demo.enabled ? sampleResumeId !== null : resumeFile !== null
  const isJobDescriptionValid = isValidJobDescription(jobDescription)
  const isAnalyzeEnabled = isResumeValid && isJobDescriptionValid
  const resultsAreStale = isStale({ matchStatus, matchedJobDescription, jobDescription })
  // Analyze Match stays disabled for the whole upload -> profile -> match
  // sequence, not just the upload, so it can't upload the same resume twice.
  const busyStep =
    uploadStatus === 'uploading'
      ? 'uploading'
      : profileStatus === 'loading'
        ? 'profiling'
        : matchStatus === 'loading'
          ? 'matching'
          : null
  const gate = analysisGate({
    hasUpload: uploadResult !== null,
    matchStatus,
    matchedJobDescription,
    jobDescription,
    analysisStatus,
    useExternalAi,
    analyzedResumeGone,
    busy: busyStep !== null,
  })

  function resetResults() {
    // Anything still in flight belongs to the previous file or session: let it
    // finish, but its results are discarded (see InFlightGuard).
    analyzeGuard.cancel()
    analysisGuard.cancel()
    setUploadStatus('idle')
    setUploadResult(null)
    setUploadErrorMessage(null)
    setProfileStatus('idle')
    setProfileResult(null)
    setProfileErrorMessage(null)
    setMatchStatus('idle')
    setMatchResult(null)
    setMatchErrorMessage(null)
    setMatchedJobDescription(null)
    setAnalysisStatus('idle')
    setAnalysisResult(null)
    setAnalysisErrorMessage(null)
    setAnalyzedResumeGone(false)
  }

  function handleResumeFileSelected(file: File | null) {
    setResumeFile(file)
    resetResults()
  }

  function handleSampleResumeSelected(sampleId: string | null) {
    setSampleResumeId(sampleId)
    resetResults()
  }

  function clearSession() {
    // Clear this session's inputs and results so they can't reappear, or be
    // submitted, for whoever logs in next: the selected file is not shown
    // after logging in again, so leaving it set would upload the previous
    // user's resume into the next account.
    resetResults()
    setResumeFile(CLEARED_INPUTS.resumeFile)
    setSampleResumeId(CLEARED_INPUTS.sampleResumeId)
    setAccountExpiry(null)
    setJobDescription(CLEARED_INPUTS.jobDescription)
    setUseExternalAi(CLEARED_INPUTS.useExternalAi)
  }

  function handleLogoutClick() {
    clearSession()
    auth.logout()
  }

  function handleUnauthorized() {
    clearSession()
    auth.handleUnauthorized()
  }

  function handleAccountDeleted() {
    clearSession()
    auth.handleAccountDeleted()
    // The confirmation is shown on the login card, at the top of the page.
    document.getElementById('upload')?.scrollIntoView({ block: 'start' })
  }

  function handleResumeDeleted(resumeId: string) {
    // The results on screen describe a resume that no longer exists.
    if (!resultsSurviveDeletion(uploadResult?.id, resumeId)) {
      resetResults()
    }
  }

  async function handleAnalyzeClick() {
    const source: ResumeSource | null = demo.enabled
      ? sampleResumeId !== null
        ? { kind: 'sample', sampleId: sampleResumeId }
        : null
      : resumeFile !== null
        ? { kind: 'file', file: resumeFile }
        : null
    if (!isAnalyzeEnabled || source === null) {
      return
    }
    const token = analyzeGuard.tryStart()
    if (token === null) {
      return
    }
    // A new Analyze Match supersedes any AI analysis still running for the old result.
    analysisGuard.cancel()
    try {
      await runAnalyzeMatch(token, source, jobDescription,
        useExternalAi && aiCapabilities.semanticMatchingAvailable)
    } finally {
      analyzeGuard.finish(token)
    }
  }

  async function runAnalyzeMatch(
    token: number,
    source: ResumeSource,
    jobDescriptionText: string,
    semanticRequested: boolean,
  ) {
    const isCurrent = () => analyzeGuard.isCurrent(token)
    setUploadStatus('uploading')
    setUploadErrorMessage(null)
    setProfileStatus('idle')
    setProfileResult(null)
    setProfileErrorMessage(null)
    setMatchStatus('idle')
    setMatchResult(null)
    setMatchErrorMessage(null)
    setMatchedJobDescription(null)
    setAnalysisStatus('idle')
    setAnalysisResult(null)
    setAnalysisErrorMessage(null)
    setAnalyzedResumeGone(false)

    try {
      const result =
        source.kind === 'file' ? await uploadResume(source.file) : await addSampleResume(source.sampleId)
      if (!isCurrent()) {
        return
      }
      setUploadResult(result)
      setUploadStatus('success')
      setLibraryRefreshKey((key) => key + 1)

      setProfileStatus('loading')
      try {
        const profile = await fetchResumeProfile(result.id)
        if (!isCurrent()) {
          return
        }
        setProfileResult(profile)
        setProfileStatus('success')
      } catch (profileErr) {
        if (!isCurrent()) {
          return
        }
        if (profileErr instanceof UnauthorizedError) {
          handleUnauthorized()
          return
        }
        const profileMessage =
          profileErr instanceof ResumeProfileError
            ? profileErr.message
            : 'Could not load the resume profile.'
        setProfileErrorMessage(profileMessage)
        setProfileStatus('error')
      }

      setMatchStatus('loading')
      try {
        const match = await fetchResumeMatch(result.id, jobDescriptionText, semanticRequested)
        if (!isCurrent()) {
          return
        }
        setMatchResult(match)
        setMatchedJobDescription(jobDescriptionText)
        setMatchStatus('success')
      } catch (matchErr) {
        if (!isCurrent()) {
          return
        }
        if (matchErr instanceof UnauthorizedError) {
          handleUnauthorized()
          return
        }
        const matchMessage =
          matchErr instanceof ResumeMatchError
            ? matchErr.message
            : 'Could not calculate the match score.'
        setMatchErrorMessage(matchMessage)
        setMatchStatus('error')
      }
    } catch (err) {
      if (!isCurrent()) {
        return
      }
      if (err instanceof UnauthorizedError) {
        handleUnauthorized()
        return
      }
      const message =
        err instanceof ResumeUploadError ? err.message : 'Upload failed. Please try again.'
      setUploadErrorMessage(message)
      setUploadStatus('error')
    }
  }

  async function handleGenerateAnalysisClick() {
    if (!gate.enabled || !uploadResult || matchedJobDescription === null) {
      return
    }
    const token = analysisGuard.tryStart()
    if (token === null) {
      return
    }
    const isCurrent = () => analysisGuard.isCurrent(token)

    setAnalysisStatus('loading')
    setAnalysisErrorMessage(null)

    try {
      // The job description of the match on screen, not whatever is in the box now.
      const analysis = await fetchResumeAnalysis(uploadResult.id, matchedJobDescription, useExternalAi)
      if (!isCurrent()) {
        return
      }
      setAnalysisResult(analysis)
      setAnalysisStatus('success')
    } catch (analysisErr) {
      if (!isCurrent()) {
        return
      }
      if (analysisErr instanceof UnauthorizedError) {
        handleUnauthorized()
        return
      }
      const analysisMessage =
        analysisErr instanceof ResumeAnalysisError
          ? analysisErr.message
          : 'Could not generate the AI analysis.'
      if (analysisErr instanceof ResumeAnalysisError && analysisErr.resumeGone) {
        // Deleted elsewhere: retrying cannot help, and My Resumes is out of date.
        setAnalyzedResumeGone(true)
        setLibraryRefreshKey((key) => key + 1)
      }
      setAnalysisErrorMessage(analysisMessage)
      setAnalysisStatus('error')
    } finally {
      analysisGuard.finish(token)
    }
  }

  return (
    <div className="page">
      <header className="navbar">
        <div className="navbar__inner">
          <a className="brand" href="#top">
            <span className="brand__name">ResumeMatch AI</span>
            <span className="badge">AI Powered</span>
          </a>
          <nav className="nav-links" aria-label="Main navigation">
            <a href="#top">Home</a>
            <a href="#how-it-works">How It Works</a>
          </nav>
          {auth.isAuthenticated ? (
            <button type="button" className="btn btn--secondary" onClick={handleLogoutClick}>
              Log Out
            </button>
          ) : (
            <a className="btn btn--primary" href="#upload">
              Get Started
            </a>
          )}
        </div>
      </header>

      <main>
        <section className="hero" id="top">
          <h1>Match Your Resume to the Right Job</h1>
          <p className="hero__description">
            {demo.enabled
              ? 'Choose a sample resume and a sample job description to see how well they align, ' +
                'and which skills match or are missing.'
              : 'Upload your resume and paste a job description to instantly see ' +
                'how well they align, so you can tailor your application before you apply.'}
          </p>
          <div className="feature-pills">
            <span className="pill">Skill Match Analysis</span>
            <span className="pill">Missing Keyword Detection</span>
          </div>
        </section>

        {demo.enabled && (
          <div className="status-panel-wrapper">
            <DemoNotice
              retentionDays={demo.retentionDays}
              expiryDescription={auth.isAuthenticated ? describeExpiry(accountExpiry, new Date()) : null}
            />
          </div>
        )}

        <section
          className="workspace"
          id="upload"
          aria-label="Resume and job description input"
        >
          {auth.isAuthenticated ? (
            <>
              {demo.enabled ? (
                <SampleResumeCard
                  samples={demo.sampleResumes}
                  selectedId={sampleResumeId}
                  disabled={busyStep !== null}
                  onSelected={handleSampleResumeSelected}
                />
              ) : (
                <ResumeUploadCard onFileSelected={handleResumeFileSelected} />
              )}

              <JobDescriptionCard
                value={jobDescription}
                onChange={setJobDescription}
                isAnalyzeEnabled={isAnalyzeEnabled}
                busyStep={busyStep}
                onAnalyzeClick={handleAnalyzeClick}
                samples={demo.enabled ? demo.sampleJobDescriptions : undefined}
              />

              {anyExternalAi(aiCapabilities) && (
                <ExternalAiConsent
                  capabilities={aiCapabilities}
                  checked={useExternalAi}
                  disabled={busyStep !== null || analysisStatus === 'loading'}
                  onChange={setUseExternalAi}
                />
              )}
            </>
          ) : (
            <AuthCard
              isSubmitting={auth.isSubmitting}
              errorMessage={auth.errorMessage}
              noticeMessage={auth.noticeMessage}
              onSubmit={auth.submit}
              demoRetentionDays={demo.enabled ? demo.retentionDays : undefined}
            />
          )}
        </section>

        {auth.isAuthenticated && (uploadStatus === 'success' || uploadStatus === 'error') && (
          <div className="status-panel-wrapper">
            <UploadStatusPanel
              status={uploadStatus}
              result={uploadResult}
              errorMessage={uploadErrorMessage}
              isSample={demo.enabled}
            />
          </div>
        )}

        {auth.isAuthenticated && profileStatus !== 'idle' && (
          <div className="status-panel-wrapper">
            <ResumeProfilePanel
              status={profileStatus}
              result={profileResult}
              errorMessage={profileErrorMessage}
            />
          </div>
        )}

        {auth.isAuthenticated && matchStatus !== 'idle' && (
          <div className="status-panel-wrapper">
            <MatchResultPanel
              status={matchStatus}
              result={matchResult}
              errorMessage={matchErrorMessage}
              stale={resultsAreStale}
            />
          </div>
        )}

        {auth.isAuthenticated && matchStatus === 'success' && aiCapabilities.aiAnalysisAvailable && (
          <div className="status-panel-wrapper">
            <button
              type="button"
              className="btn btn--secondary"
              disabled={!gate.enabled}
              aria-busy={analysisStatus === 'loading'}
              aria-describedby={gate.hint ? `ai-analysis-${gate.hint}-hint` : undefined}
              onClick={handleGenerateAnalysisClick}
            >
              {gate.label}
            </button>
            {gate.hint === 'gone' && (
              <p className="dropzone__hint" id="ai-analysis-gone-hint">
                Run Analyze Match again to upload the resume and analyse it.
              </p>
            )}
            {gate.hint === 'consent' && (
              <p className="dropzone__hint" id="ai-analysis-consent-hint">
                Tick &quot;Use external AI&quot; above to enable AI analysis.
              </p>
            )}
            {gate.hint === 'stale' && (
              <p className="dropzone__hint" id="ai-analysis-stale-hint">
                The job description has changed: run Analyze Match again before generating an AI analysis.
              </p>
            )}
          </div>
        )}

        {auth.isAuthenticated && analysisStatus !== 'idle' && (
          <div className="status-panel-wrapper">
            <AiAnalysisPanel
              status={analysisStatus}
              result={analysisResult}
              errorMessage={analysisErrorMessage}
              stale={resultsAreStale}
            />
          </div>
        )}

        {auth.isAuthenticated && (
          <div className="status-panel-wrapper">
            <MyResumesPanel
              refreshKey={libraryRefreshKey}
              actionsDisabled={busyStep !== null || analysisStatus === 'loading'}
              onUnauthorized={handleUnauthorized}
              onDeleted={handleResumeDeleted}
              isDemo={demo.enabled}
            />
          </div>
        )}

        {auth.isAuthenticated && (
          <div className="status-panel-wrapper">
            <DeleteAccountPanel
              actionsDisabled={busyStep !== null || analysisStatus === 'loading'}
              onUnauthorized={handleUnauthorized}
              onDeleted={handleAccountDeleted}
            />
          </div>
        )}

        <div className="status-panel-wrapper">
          <PrivacyNotice demoRetentionDays={demo.enabled ? demo.retentionDays : undefined} />
        </div>

        <section
          className="how-it-works"
          id="how-it-works"
          aria-label="How it works"
        >
          <h2 className="section-title">How It Works</h2>
          <ol className="steps">
            <li className="step">
              <span className="step__number" aria-hidden="true">1</span>
              <h3>{demo.enabled ? 'Choose a Resume' : 'Upload Resume'}</h3>
              <p>{demo.enabled ? 'Pick one of the sample resumes.' : 'Add your resume in PDF or DOCX format.'}</p>
            </li>
            <li className="step">
              <span className="step__number" aria-hidden="true">2</span>
              <h3>{demo.enabled ? 'Choose a Job' : 'Add Job Description'}</h3>
              <p>{demo.enabled ? 'Pick one of the sample job descriptions.' : 'Paste the job posting you are applying for.'}</p>
            </li>
            <li className="step">
              <span className="step__number" aria-hidden="true">3</span>
              <h3>View Match Results</h3>
              <p>See your compatibility score and suggestions.</p>
            </li>
          </ol>
        </section>
      </main>
    </div>
  )
}

export default App
