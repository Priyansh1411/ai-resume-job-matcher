type PrivacyNoticeProps = {
  /** Public demo: accounts are deleted after this many days. */
  demoRetentionDays?: number
}

// What happens to a resume, in plain words. Deliberately descriptive only:
// no legal or regulatory compliance is claimed. Keep in step with
// docs/privacy.md and the backend's actual behaviour.
function PrivacyNotice({ demoRetentionDays }: PrivacyNoticeProps) {
  if (demoRetentionDays !== undefined) {
    return <DemoPrivacyNotice retentionDays={demoRetentionDays} />
  }
  return (
    <section className="privacy-notice" aria-labelledby="privacy-notice-title">
      <h2 id="privacy-notice-title" className="privacy-notice__title">
        How your resume is handled
      </h2>
      <ul className="privacy-notice__list">
        <li>
          <strong>Processed:</strong> the text of the resume you upload, from which your name,
          email, phone number and skills are detected, and the job description you paste.
        </li>
        <li>
          <strong>Kept:</strong> the extracted text, the detected details and skills, and the
          file&apos;s name, type and size, until you delete the resume or your account. The original file is not
          stored, and match results, AI analyses and job descriptions are not saved.
        </li>
        <li>
          <strong>External AI:</strong> only if this server has AI features turned on and you tick
          &quot;Use external AI&quot;. Then a copy of your resume text, with email addresses, phone
          numbers, links and your name removed where detected, and the job description are sent to its
          configured AI provider. That removal is not perfect anonymisation. The provider&apos;s own
          data policies apply. Without it, matching stays keyword-only on this server.
        </li>
        <li>
          <strong>Deleting</strong> a resume under My Resumes permanently removes its text, details
          and skills from this application&apos;s database. Deleting your account under Delete
          Account does the same for every resume in it, removes your email address and password
          hash, and logs out all your sessions. Neither recalls anything already sent to an AI
          provider, or anything in a backup the server&apos;s operator has made. Deleting your
          account needs your current password, and there is no password reset.
        </li>
      </ul>
    </section>
  )
}

// The public demo: what it accepts is limited by the server, what it keeps
// is deleted after a fixed time. See docs/privacy.md, "Public demo mode".
function DemoPrivacyNotice({ retentionDays }: { retentionDays: number }) {
  return (
    <section className="privacy-notice" aria-labelledby="privacy-notice-title">
      <h2 id="privacy-notice-title" className="privacy-notice__title">
        How your data is handled in this demo
      </h2>
      <ul className="privacy-notice__list">
        <li>
          <strong>Processed:</strong> the email address and password you register with, and the sample resumes and
          job descriptions you choose. The server accepts no other resume or job description in this demo.
        </li>
        <li>
          <strong>Kept:</strong> your email address, a hash of your password, and the sample resumes you add, until you
          delete them or, at the latest, {retentionDays} days after you registered. At that moment the account stops
          working, and it is deleted with everything in it shortly afterwards. Signing in again does not extend it.
          Match results and job descriptions are not saved.
        </li>
        <li>
          <strong>Also recorded:</strong> the web server&apos;s access log notes each request&apos;s IP address,
          time and page, and the application&apos;s logs note errors and counts. These are kept by the server&apos;s
          operator for as long as its log settings say, separately from your account, and are not deleted with it.
        </li>
        <li>
          <strong>External AI:</strong> turned off in this demo. Nothing is sent to an AI provider.
        </li>
        <li>
          <strong>Deleting</strong> your account early, under Delete Account, removes it and everything in it from
          this application&apos;s database at once and logs out all your sessions. It needs your current password,
          and there is no password reset. Neither early nor automatic deletion reaches a backup the server&apos;s
          operator has made; a restored backup brings back what it holds until that account&apos;s own deletion date.
        </li>
      </ul>
    </section>
  )
}

export default PrivacyNotice
