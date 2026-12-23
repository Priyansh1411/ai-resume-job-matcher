# Resume data: what is processed, kept and deleted

This describes what the application does with a resume, as implemented. It
describes behaviour only. It makes no claim of compliance with any law,
regulation or standard, and operators who need one must assess it
themselves. The short version shown to users is `frontend/src/PrivacyNotice.tsx`.
Keep the two in step with the code.

## What is processed

| Data | Where it comes from | Used for |
|---|---|---|
| The uploaded file (PDF or DOCX, at most 10 MB) | The user | Text extraction only |
| Extracted resume text | Text extraction | Skill and contact detection, matching, AI analysis |
| Full name, email, phone (as detected) | Rule-based extraction from the text | Shown on the profile panel |
| Skills (dictionary terms found in the text) | Rule-based extraction | Matching |
| Job description text | The user, per request | That one match or analysis request |
| Account email and a BCrypt hash of the password | Registration | Sign-in |

## What is kept, and for how long

| Data | Stored in | Kept until |
|---|---|---|
| Original filename, content type, size, processing status, upload time | `resumes` | The resume is deleted |
| Extracted text | `resumes.extracted_text` | The resume is deleted |
| Detected name, email, phone | `resume_profiles` | The resume is deleted |
| Detected skills | `resume_skills` | The resume is deleted |
| Account email, password hash | `users` | Indefinitely: there is no account deletion yet (see below) |
| Logged-out token ids (issuer, token id, user id, expiry; never the token) | `revoked_tokens` | The token's own expiry, then the hourly cleanup removes the row |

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

There is no automatic expiry. A resume is kept until its owner deletes it.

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
- copies in database backups, if the operator takes any;
- the user's account;
- application logs. These hold request ids, resume ids and status, not
  resume contents.

`GET /api/resumes` lists the caller's own resumes, newest first and capped at
100, with the total count. Each entry carries only id, filename, type, size,
status and upload time. The text and the profile are never part of the list.

## Not implemented yet: needs and risks

These are known gaps, documented rather than built in this change.

- **Account deletion.** There is no way for a user to delete their account.
  A row deleted from `users` by hand would *not* delete that user's resumes:
  `resumes.owner_id` references `users(id)` `ON DELETE SET NULL` (V5), so the
  resumes would stay in the database, orphaned and reachable by nobody
  through the API, including their extracted text and detected contact
  details. Account deletion must delete the user's resumes first, in the same
  transaction, and revoke or outlive the user's tokens. The foreign key
  should then become `ON DELETE CASCADE` or `RESTRICT`.
- **Password reset.** There is none. A user who forgets their password loses
  access to their resumes, and nobody can delete them on that user's
  behalf except an operator directly in the database. Reset needs a verified
  email channel and short-lived single-use tokens, and its own rate limits.
- **Retention policy.** Resumes are kept until deleted, with no maximum age.
  An operator who needs a retention period would add a scheduled purge by
  `resumes.created_at`, which removes profiles and skills through the same
  cascades, and say so in the notice.
- **Match history.** None is stored, which is the more private default. If it
  is ever added, it needs its own deletion path and must be deleted together
  with the resume it refers to.
- **Data export.** There is no endpoint that returns all of a user's data.
