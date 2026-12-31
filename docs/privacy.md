# Resume data: what is processed, kept and deleted

This describes what the application does with a resume, as implemented. It
describes behaviour only. It makes no claim of compliance with any law,
regulation or standard, and operators who need one must assess it
themselves. The short version shown to users is `frontend/src/PrivacyNotice.tsx`,
which has a second version for the [public demo mode](#public-demo-mode).
Keep them in step with the code.

## What is processed

| Data | Where it comes from | Used for |
|---|---|---|
| The uploaded file (PDF or DOCX, at most 10 MB, within the [upload limits](deployment.md#uploads)) | The user | Text extraction only (see below for where the file itself is held) |
| Extracted resume text | Text extraction | Skill and contact detection, matching, AI analysis |
| Full name, email, phone (as detected) | Rule-based extraction from the text | Shown on the profile panel |
| Skills (dictionary terms found in the text) | Rule-based extraction | Matching |
| Job description text | The user, per request | That one match or analysis request |
| Account email and a BCrypt hash of the password | Registration | Sign-in |

## What is kept, and for how long

| Data | Stored in | Kept until |
|---|---|---|
| Original filename, content type, size, processing status, upload time | `resumes` | The resume, or its owner's account, is deleted |
| Extracted text | `resumes.extracted_text` | The resume, or its owner's account, is deleted |
| Detected name, email, phone | `resume_profiles` | The resume, or its owner's account, is deleted |
| Detected skills | `resume_skills` | The resume, or its owner's account, is deleted |
| Account email, password hash | `users` | The account is deleted |
| Account expiry (public demo only; NULL otherwise) | `users.expires_at` | The account is deleted |
| Logged-out token ids (issuer, token id, user id, expiry; never the token), including the token used to delete an account | `revoked_tokens` | The token's own expiry (at most 24 hours by default), then the hourly cleanup removes the row |

Not kept at all:

- **The original file.** It is read in memory, or briefly in the servlet
  container's temporary directory while the request is being processed, and
  is not stored. Spring deletes that temporary copy at the end of the
  request. If the process were killed mid-request, the copy could remain in
  the container's temporary directory until the container is recreated.
- **Match results, AI analyses and job descriptions.** They are computed per
  request and returned. Nothing records them, so there is no match history.
- **Embeddings.** When semantic matching is enabled, they are requested from
  the provider per match and discarded after computing the score.

Outside the [public demo mode](#public-demo-mode), which is off by default,
there is no automatic expiry: a resume is kept until its owner deletes it or
deletes their account. In the demo, an account and everything in it are
deleted seven days after registration at the latest.

A refused upload (a file over a [limit](deployment.md#uploads), or whose
content isn't the type it claims) stores nothing at all, not even a FAILED
resume. A readable-looking file that can't be parsed is still stored as a
FAILED resume (filename, type, size; no text), as before. The refusal metric
`resume.upload.rejected` is tagged only with a fixed reason; the application
logs no filename or document content for it. PDFBox and POI may log their own
warnings about a malformed document's structure; those name parts of the
file's format, not its text, but they are not reviewed line by line.

## When an external AI provider is involved

Two switches must both be on before anything leaves the server:

1. **The operator** enables the feature (`MATCHING_SEMANTIC_ENABLED`,
   `ANALYSIS_ENABLED`, both off by default).
2. **The user** opts in, per session, with "Use external AI" (off by default).
   The API enforces this too: a match request uses the provider only with
   `"useExternalAi": true`, and an analysis request without
   `"externalAiConsent": true` is refused with 400 before anything is sent.
   Without the opt-in, matching is keyword-only and nothing is sent.

What is sent, after opting in:

- **Semantic matching:** a minimised copy of the resume's extracted text and
  of the job description, to the configured embeddings endpoint.
- **AI analysis:** a minimised copy of both documents, the keyword match
  breakdown (matched and missing skills) and fixed instructions, to the
  configured chat endpoint.

**Minimisation** is deterministic and conservative, not anonymisation. It
replaces:

- email addresses, phone numbers and web or profile links;
- labelled personal attributes (date of birth, age, gender, marital status,
  nationality, religion, passport or national id numbers);
- the candidate's name, when the document starts with a line that reads like
  one.

A name written differently elsewhere, a street address, employers, schools
and anything else identifying can still be sent. The stored resume is never
changed.

**Size limits.** Each request is size-limited (see
[ai-safeguards.md](ai-safeguards.md)). A document over the limit is shortened
from the end, whole lines first, and the provider is told that the rest was
not included. The result then carries a notice saying only part was used.

Whatever the provider retains is governed by its own terms and the operator's
agreement with it, not by this application. Provider errors are logged by
status and cause only. Prompts, resume text and provider responses are not
logged. This is verified by the E2E `ai` suite, which uses synthetic canary
values (scenarios AI20 and AI23), and by backend tests.

## Deleting a resume

`DELETE /api/resumes/{id}` (the Delete button under My Resumes) removes, in
one database statement and transaction:

- the `resumes` row, including the extracted text;
- its `resume_profiles` row (name, email, phone);
- its `resume_skills` rows.

The last two go through the `ON DELETE CASCADE` foreign keys of the V2 and V3
migrations.

Only the owner can delete a resume. The delete is scoped to the caller in the
same statement, so another user's resume, or one already deleted, gets the
same 404 as an id that never existed, and nothing is removed.

Deleting does **not** remove:

- anything already sent to an AI provider;
- copies in database backups, if the operator takes any (see
  [Backups](#backups-and-deleted-data));
- the user's account (see [Deleting an account](#deleting-an-account));
- application logs. These hold request ids, resume ids and status, not
  resume contents.

`GET /api/resumes` lists the caller's own resumes, newest first and capped at
100, with the total count. Each entry carries only id, filename, type, size,
status and upload time. The text and the profile are never part of the list.

## Deleting an account

`DELETE /api/account` (Delete Account, below My Resumes) permanently deletes
the caller's own account. There is no account id in the request: a token can
only ever delete the account it was issued to.

It requires all three of:

- a valid, unrevoked token for an account that still exists (otherwise 401);
- `"confirmation": "DELETE"`, exactly (otherwise 400, nothing deleted);
- `"currentPassword"`, the account's password (otherwise 403, nothing
  deleted). Each attempt spends the same per-account budget as logging in
  (`rate-limit.auth-login-per-account.*`, 5 a minute by default), so a stolen
  token can't be used to guess the password faster than the login form
  allows. Over the budget, the answer is 429 and nothing is deleted.

Then, in one database transaction, with the `users` row locked:

1. every `resumes` row the account owns is deleted, including the extracted
   text, and with it, through the V2 and V3 cascades, every `resume_profiles`
   row (name, email, phone) and `resume_skills` row;
2. the token used is recorded in `revoked_tokens`, as a logout would;
3. the `users` row (email address, password hash) is deleted.

If any step fails, the transaction is rolled back and nothing is deleted
(503 for a database failure, 500 for anything unexpected). Two deletions of
the same account at once delete it once; the other is answered 401.

**Requests already in progress can't store anything for a deleted account.**
An upload parses its document first and then writes all its rows (resume,
profile, skills) in one transaction, which starts by share-locking the
owner's `users` row. An upload whose account is deleted while its document is
being parsed finds no account, writes nothing and is answered 401. A deletion
that starts while an upload is writing waits for it, then deletes what it
wrote with the rest. Independently, the foreign keys refuse any row whose
parent is gone. Only a missing account is answered 401; any other failure
while writing is the generic 500, and the transaction leaves nothing behind
(`AccountDeletionDuringUploadIntegrationTest`).

**Every session ends, not only the one used.** Tokens are not stored, so
there is no list of an account's tokens to revoke. Instead, every request
with a valid token checks that the token's account still exists, and is
treated as unauthenticated (401) if it doesn't. If that check can't reach the
database, the request is refused with 503, never let through. Account ids are
random UUIDs, never reused, so registering again with the same email creates
a new account that no earlier token can reach.

Since migration V7, the database enforces the same rule for a `users` row
deleted any other way, such as by hand: its resumes, profiles and skills are
deleted with it (`ON DELETE CASCADE`), instead of being left without an owner
as under V5.

Deleting an account does **not** remove:

- anything already sent to an AI provider;
- copies in database backups (see below);
- the `revoked_tokens` row for the token used: a random token id, the deleted
  account's random user id and the token's expiry, removed by the hourly
  cleanup once the token would have expired anyway. A logout already in
  progress when the account is deleted can add one more such row;
- for about a minute, the account's per-account login budget. The rate
  limiter never stores the email address itself, only a keyed hash of it
  ([Rate limiting](#rate-limiting)). The entry expires once it has been
  unused for a minute, as every limiter entry does. It is not removed at
  deletion, so deleting and re-registering an account can't reset the
  password-attempt budget. The account's per-user request budgets, keyed on
  a hash of its id, are removed as soon as the deletion commits;
- application logs. Deletion logs only how many resumes were deleted, not the
  account id or email.

A user who has forgotten their password cannot delete their account: there
is no password reset (see below). Only an operator can, directly in the
database (`DELETE FROM users WHERE id = ...`; since V7 this also deletes the
account's resumes, profiles and skills).

## Rate limiting

The backend's rate limiter (`RateLimiterService`) counts requests per client,
in memory only. It is never written to disk or logged. A client is one of:

- an IP address (registration and login, and resume requests without a
  token);
- an account id (authenticated `/api/resumes` and `/api/account` requests);
- a normalised email address (the per-account password budget shared by
  login and account deletion).

None of these is stored as such. Each is replaced by a keyed hash
(HMAC-SHA256, truncated to 128 bits) under a random key generated when the
backend starts and never stored, so the limiter's memory holds no email
address, IP address or account id, and its entries can't be matched to one
by guessing. An entry is removed once it has been unused for a minute (a
full refill period, plus 5 seconds), by a sweep every minute. A backend
restart forgets them all.

At most 10,000 clients per limit are tracked
(`rate-limit.max-tracked-clients-per-tier`). If that many are active at
once, further new clients share one budget, so requests are throttled more
strictly rather than tracked without limit.

The raw IP address and email still pass through the backend's memory while
each request is handled, and IP addresses appear in nginx's access log
(see [Logs outside the database](#logs-outside-the-database)).

## Logs outside the database

Deleting a resume or an account, by hand or by the demo's expiry, removes
rows from the database. It doesn't touch these:

- **nginx's access log.** `frontend/nginx.conf` sets no `access_log`, so the
  official nginx image's default applies: one line per request with the
  client's IP address, time, request line (method and path, which can include
  a resume id but never an email address, password or document text, since
  those travel only in request bodies), status, size, referrer and user
  agent. It is written to the container's standard output, so Docker's
  logging driver keeps it: with Docker's default (`json-file`, no rotation)
  until the container is removed. This repository configures no rotation or
  retention for it; an operator must, and should state the period here and
  in the notice.
- **The backend's own log**, also on standard output and kept the same way.
  It records errors, startup and counts. The application's own log lines are
  written not to include an email address, IP address, token or document
  text; deletion and expiry log only counts. Third-party libraries' messages
  (PDFBox and POI warnings about a malformed file's structure, for example)
  are not reviewed line by line.
- **Logs and records outside this application**: the hosting provider's
  network and firewall logs, a TLS-terminating proxy or CDN in front of
  nginx, and anything the operator adds. They depend on the deployment, not
  on this repository.

## Resumes without an owner

`resumes.owner_id` was added in V5 as nullable, without a backfill, with
`ON DELETE SET NULL`. A resume has no owner (`owner_id IS NULL`) if it was:

- uploaded before V5, when uploads had no owner; or
- owned by a `users` row deleted by hand while V5's `SET NULL` was in force.

No code path creates one since V5: an upload always sets its owner, and since
V7 deleting a user deletes its resumes. Every API that reads or deletes a
resume is scoped to its owner, so ownerless resumes are reachable by nobody
through the API, and their owner can't delete them. They still hold extracted
text and detected contact details.

V7 deliberately leaves them as they are: deleting rows in a migration can't
be undone, and which rows a deployment holds is for its operator to check.
To count them (read only):

```sql
SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL;
```

To delete them, with their profiles and skills through the cascades (this
can't be undone, and should be preceded by a backup the operator then
retires):

```sql
DELETE FROM resumes WHERE owner_id IS NULL;
```

Account deletion was developed and tested without access to any
deployment's database, so no count from a real deployment is recorded here.

## Public demo mode

An explicit mode for a temporary public portfolio demo: off unless
`PUBLIC_DEMO_ENABLED=true` (`public-demo.enabled`). When it is off, nothing
here applies and the application behaves as described in the rest of this
document. The backend refuses to start in demo mode if AI analysis, semantic
matching or live evaluation is enabled, so the demo never sends text to an
AI provider.

**Inputs: sample data only, enforced by the server.** The demo offers three
synthetic sample resumes and three sample job descriptions
(`backend/.../demo/DemoSamples.java`; every person, employer, email address
and phone number in them is invented). The server enforces this, not only
the UI:

- `POST /api/resumes/upload` is refused with 403 before the request body is
  read, so an uploaded file never reaches the backend's temporary directory
  (an unauthenticated upload is still 401). The upload service refuses it
  again as a second line.
- A sample resume is added with `POST /api/resumes/samples/{id}`, which stores
  it exactly as an upload would be (text, detected details and skills).
- Matching and AI analysis accept only the sample job descriptions (ignoring
  only line endings and surrounding whitespace); anything else is 403.

What the server cannot restrict is what a user types to register. The demo
asks for a made-up email address and says it is never verified and no email
is sent to it, but nothing stops someone from registering with a real one.
**The notices are a request, not enforcement:** a real email address
registered in the demo is personal data, kept and deleted as below.

**Retention: seven days from registration, never extended.** Registration
sets `users.expires_at` to the backend's clock at registration plus exactly
seven days (UTC, to the microsecond); `users.created_at` is set by the
database when the row is written, a few milliseconds later, so the expiry
falls those milliseconds before `created_at` plus seven days, never after.
Signing in, adding resumes or any other activity never changes it. From that
instant (`now >= expires_at`, on the backend's clock):

- the account's tokens are refused (401) on every request, as for a deleted
  account, and its password no longer signs in (the same "Invalid email or
  password" as a wrong password, after the same password check);
- an upload or sample already past the sign-in check stores nothing: the
  write re-checks the account under its row lock (401);
- registering the same email address again deletes the expired account and
  everything in it first, then creates a new, empty account.

The **retention cleanup** then deletes the account with its resumes, profiles
and skills, as an account deletion does
([Deleting an account](#deleting-an-account)). It runs one minute after the
backend starts and every 15 minutes after that run ends
(`public-demo.cleanup.initial-delay`, `.interval`), so an expired account is
normally gone within about 15 minutes of expiring; it can't be used in the
meantime. Each run handles at most 10 batches of 100 accounts, oldest expiry
first, and the next run continues. Each account is deleted in its own
transaction, holding the account's row lock, so it serialises with an upload
in progress (which is waited for and then deleted too), with the owner's own
deletion (whichever is second finds nothing to do), and with another run. A
run that fails part-way leaves only whole accounts deleted and retries the
rest next time. It logs counts only, never an account id or email.

`PUBLIC_DEMO_CLEANUP_MODE=dry-run` makes it count and log what it would
delete without deleting anything. `PUBLIC_DEMO_CLEANUP_ENABLED` turns the
cleanup on or off independently; by default it is on exactly when the demo
is.

**Existing accounts are never affected.** Migration V8 adds `expires_at` as
NULL for every account that already exists, and NULL never expires. Turning
the demo on for an existing database therefore deletes nothing that was
there before; only accounts registered while the demo is on expire. (V8 is
tested on a populated database: `AccountExpiryMigrationIntegrationTest`.)

**Turning the demo off again.** Accounts registered during the demo keep
their expiry and still stop working at it, but they are deleted only while
the cleanup runs, which is off by default once the demo is. Leave
`PUBLIC_DEMO_CLEANUP_ENABLED=true` until they are gone, or delete them.

**Resumes without an owner** ([below](#resumes-without-an-owner)) are not
touched by the cleanup unless `PUBLIC_DEMO_CLEANUP_OWNERLESS_RESUMES` is
`dry-run` (count only) or `delete`. The default is `off`: deleting them in a
real deployment is the repository owner's decision, never a default. Tested
only on synthetic test databases.

**What the seven days don't cover**: the logs listed under
[Logs outside the database](#logs-outside-the-database), kept for as long as
the operator's log settings say; `revoked_tokens` rows of logged-out tokens
(random ids only), kept until those tokens would have expired, at most 24
hours by default; the rate limiter's keyed hashes, at most about a minute
after last use; and backups, below.

There is no password reset in the demo either: a forgotten password means
waiting for the account to expire, as the demo's notices say.

## Backups and deleted data

Deletion, of a resume or an account, removes the rows from the **active
database** at once, in the transaction described above.

**Backups** are separate. This repository's configuration makes none: the
database lives on one Docker volume (`mysql-data`), with no backup job. An
operator who adds backups, as a production deployment should, must account
for the following:

- A backup taken before a deletion still contains the deleted rows until the
  backup itself is deleted. Deleted data then persists for as long as the
  backup retention period, and the operator should state that period here and
  in the notice.
- Restoring such a backup brings deleted accounts and resumes back. After a
  restore, deletions made since the backup was taken must be applied again
  before the service is reopened. Nothing records them yet, so this needs a
  deletion log, or restores limited to backups newer than the last deletion.
- Backups hold the same personal data as the database and need the same
  protection (encryption at rest, restricted access).
- In the [public demo](#public-demo-mode), a backup holds accounts for as
  long as the backup is kept, not seven days. Keep demo backups no longer
  than seven days, or take none (the demo's data is meant to be disposable).
  A restored backup brings back each account with its own `expires_at`:
  those already past it can't be used and are deleted by the next cleanup
  run; the others, including any deleted early by their owners since the
  backup, are back and usable, by whoever knows the password, until their
  original expiry. Nothing replays early deletions yet.

## Not implemented yet: needs and risks

These are known gaps, documented rather than built in this change.

- **Password reset.** There is none. A user who forgets their password loses
  access to their resumes and can't delete them or the account, since both
  need a logged-in session and account deletion needs the current password.
  Only an operator can delete them, directly in the database. Reset needs a
  verified email channel and short-lived single-use tokens, and its own rate
  limits.
- **Ownerless resumes from before V5** are not deleted automatically (see
  [Resumes without an owner](#resumes-without-an-owner)). The demo's cleanup
  can count or delete them, but only when explicitly configured
  (`PUBLIC_DEMO_CLEANUP_OWNERLESS_RESUMES`, default `off`). No existing rows
  are to be deleted without the repository owner's separate approval.
- **Retention outside the demo.** Outside the [public demo
  mode](#public-demo-mode), resumes and accounts are kept until deleted, with
  no maximum age. The demo's seven-day retention applies only to accounts
  registered while it is on.
- **Match history.** None is stored, which is the more private default. If it
  is ever added, it needs its own deletion path and must be deleted together
  with the resume it refers to.
- **Data export.** There is no endpoint that returns all of a user's data.
