// What happens to a resume, in plain words. Deliberately descriptive only:
// no legal or regulatory compliance is claimed. Keep in step with
// docs/privacy.md and the backend's actual behaviour.
function PrivacyNotice() {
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

export default PrivacyNotice
