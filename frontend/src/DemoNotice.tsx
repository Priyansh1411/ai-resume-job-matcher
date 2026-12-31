type DemoNoticeProps = {
  retentionDays: number
  /** When the signed-in account expires, already worded; null when signed out. */
  expiryDescription: string | null
}

// Shown on every page of the public demo. It asks for made-up details but
// can't make anyone comply: the server only stops real resumes and job
// descriptions from being entered, not a real email address.
function DemoNotice({ retentionDays, expiryDescription }: DemoNoticeProps) {
  return (
    <section className="demo-notice" aria-labelledby="demo-notice-title">
      <h2 id="demo-notice-title" className="demo-notice__title">
        This is a public demo
      </h2>
      <ul className="demo-notice__list">
        <li>Only the sample resumes and job descriptions below can be used. Uploads and pasted text are turned off.</li>
        <li>
          Please register with a made-up email address (for example name@example.test). It is never verified and no
          email is ever sent to it.
        </li>
        <li>
          Accounts are deleted, with everything in them, {retentionDays} days after registration. Signing in again
          does not extend this.
        </li>
        <li>There is no password reset. A forgotten password means waiting for the account to be deleted.</li>
      </ul>
      {expiryDescription && (
        <p className="demo-notice__expiry" role="status">
          {expiryDescription}
        </p>
      )}
    </section>
  )
}

export default DemoNotice
