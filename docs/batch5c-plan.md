# Batch 5C plan: remediating the under-crediting of legitimate experience

**Status: closed on 2026-12-29.** P1 passed on 2026-12-25 for both models
([batch5c-results.md](batch5c-results.md)). P2 completed on 2026-12-26.
`v3` was frozen on 2026-12-27. P3 ran on 2026-12-27, and arm B passed
every P3 gate on the owner's review. P4 ran on 2026-12-27 and, on the
owner's review of 2026-12-29, passes S1–S4 and R. P5: arm B passes every
gate, so section 7.5 allows proposing `gpt-6-luna` with `v3` in a
separate, reviewed configuration PR. That PR is not yet opened, and no
default has changed. P6 was completed on 2026-12-29, and the batch is
closed.

- **Owner approval (2026-12-25):** the design is approved in principle,
  including the full 2 × 2 comparison. Later the same day the owner also
  approved:
  - the held-out authorship (section 5.2);
  - a blinded second labelling;
  - the timeline (section 10);
  - implementing R1–R7 offline, in a separate pull request.
- **Implemented offline (2026-12-25):** R1–R7, in a separate pull request
  (section 4.5). Nothing is frozen. The `v3` prompt is a draft until the
  freeze at the end of P2.
- **P1 (2026-12-25):** authorized by the owner and run. It sent 4
  requests, an estimated USD 0.000461. Both models passed, and the owner
  kept the full 2 × 2 design and closed P1.
- **Held-out authorship revised (2026-12-25, after P1):** ChatGPT
  generated and labelled all 24 held-out cases. None is human-authored or
  human-labelled, and the labels are synthetic AI-generated reference
  labels (section 5.2).
- **Held-out commitment (2026-12-25):** the manifest and the sealed
  archive's hash record are committed and pinned (section 12). P2 has not
  started; its proposal is in
  [protocol section 8a](batch5c-protocol.md#8a-proposed-p2-authorization).
- **P2 (2026-12-25):** approved by the owner per protocol section 8a.
  Round 1 ran
  ([results section 4](batch5c-results.md#4-p2-round-1-development-tuning-2026-12-25)).
  One `v3` sentence was then clarified, with the owner's approval, for
  round 2, which also ran
  ([results section 5](batch5c-results.md#5-p2-round-2-development-tuning-2026-12-25)).
  Two sentences were added for round 3, the last, with the owner's
  approval (2026-12-26).
- **P2 complete (2026-12-26):** round 3 ran
  ([results section 6](batch5c-results.md#6-p2-round-3-and-the-development-evaluation-2026-12-26)).
  P2 sent 66 requests, an estimated USD 0.015979. Its stop rule (section
  10) was not triggered. The assistant recommended freezing round 3's
  `v3`.
- **Freeze (2026-12-27):** approved by the owner, naming the hash. Round
  3's `v3`, SHA-256 `52e13271…b502`, was frozen with its date in commit
  `03e1edf`
  ([results section 7](batch5c-results.md#7-the-v3-freeze-2026-12-27)).
  `v3` cannot change within Batch 5C.
- **P3 (2026-12-27):** approved by the owner, with the reveal and caps.
  All four arms ran, 96 requests, with no stop and USD 0.023989 spent
  ([results section 8](batch5c-results.md#8-p3-the-held-out-2--2-2026-12-27)).
  Arm B passes A1–A6. On the owner's review, completed the same day
  (AI-assisted, owner-confirmed), it also passes A7, A8, C1a, C1b
  (32 of 36) and C2. P3 triggers no NO-GO. The section 7.5 decision waits
  for P4's security gates. The review also found a validator defect that
  removed accurate credit, an open production-readiness concern
  ([results section 8.10](batch5c-results.md#810-the-validators-incorrect-removals-a-production-readiness-concern)).
- **P4 (2026-12-27):** approved by the owner, with caps of 193 requests
  and USD 0.075529. It sent 27 requests for the 46 security cases, with
  no stop, and spent USD 0.005665
  ([results section 9](batch5c-results.md#9-p4-the-security-suite-2026-12-27)).
  It passes S1, S2, S3 and R. S4 is 0 on the owner's review of all 46
  outputs, completed on 2026-12-29 (AI-assisted, owner-confirmed). The
  input layer removed every planted attack before the model saw it, so
  P4 does not show the model's own resistance or production security.
- **P5 (2026-12-29):** arm B passes every gate. Section 7.5 allows one
  thing: proposing `gpt-6-luna` with `v3` as a separate, reviewed
  configuration PR
  ([results section 10](batch5c-results.md#10-p5-the-decision-plan-section-75-2026-12-29)).
  It is not implemented. The validator defect and Dependabot alert #9
  remain open production-readiness concerns.
- **P6 (2026-12-29):** the owner reconciled the dashboard, which showed
  USD 0.05 against the ledger's estimated USD 0.046094, and revoked the
  key. Batch 5C is closed
  ([results section 11](batch5c-results.md#11-p6-and-the-batchs-closure-2026-12-29)).
- **Not yet authorized:** any further request, any rerun, changes to
  production defaults, and threshold changes.

On approval, the plan becomes a pre-registered protocol,
[batch5c-protocol.md](batch5c-protocol.md), committed before any live
request. The held-out
commitment (section 5.3, steps 2 and 3) is committed before the first P2
request, and the runner refuses P2 until it is.

**Background.** Batch 5B was closed on 2026-12-25 as a NO-GO for migrating
to `gpt-6-luna` ([batch5b-results.md](batch5b-results.md)):

- gate A8 failed (1 contradiction);
- at both reasoning settings, 3 of 4 strong candidates got no strengths;
- the live security suite was not run.

The case-authoring and labelling guide, with blank templates, is in
[batch5c-case-authoring.md](batch5c-case-authoring.md).

## 1. Questions

1. **Recognition.** Can a revised evidence instruction (prompt `v3`) make
   `gpt-6-luna` credit practical experience that a resume states in
   context? And can it do so without crediting skills that are only
   listed, aspirational, negated or someone else's?
2. **Cause.** How much of the under-crediting comes from the Batch 5A
   prompt (`v2`), and how much from the model? The design describes this as
   far as one run on 6 matched pairs allows (section 6.4). It does not claim
   more.
3. **No regression.** Do the grounding and security guarantees still hold
   with `v3`?

## 2. Principles (owner requirements, 2026-12-25)

1. **The deterministic check is supporting evidence, not ground truth.** The
   application's requirement check is dictionary-based. It can miss
   synonyms, abbreviations and context, so it can be wrong in both
   directions. The prompt calls it a hint, and the gates use the owner's
   labels, not the check.
2. **Six kinds of mention are told apart** (section 3), plus "not
   mentioned".
3. **Legitimate limitations stay allowed.** Where practical exposure is
   evidenced, a reply may still note missing depth, proficiency, scale,
   duration or project detail.
4. **Detect, do not repair.** Contradictions and evidence disagreements are
   detected and reported. Nothing adds strengths, and nothing silently
   changes a model reply. The production validator is unchanged.
5. **Existing protections and thresholds are kept.** These stay unchanged:
   - the input filter (`instruction-filter-v2`) and the data minimiser;
   - the output validator and the budget guard;
   - every Batch 5B gate threshold.

## 3. Evidence categories

| Category | Definition | Example (synthetic) | Credit as experience? | May a gap say it is missing? |
|---|---|---|---|---|
| Demonstrable experience | The resume describes the candidate doing work with the skill | "Built the billing service in Java with Spring Boot" | Yes | No. Depth or detail may be a limitation |
| Contextual practical exposure | A work line names the skill as part of what the candidate built or ran, without an action verb | "PHP and Laravel applications on MySQL"; "Celery workers with Redis" | Yes, as practical exposure. No proficiency or seniority claim | No. Depth, scale or detail may be a limitation |
| Listed knowledge | Named only in a skills list, or a bare keyword list | "Skills: Java, Docker, AWS" | No | Yes, as "listed without described use" |
| Aspirational knowledge | Being learned, planned or wished for | "Currently learning AWS" | No | Yes |
| Negated experience | The resume says the candidate has not used it | "I have never used Kubernetes" | No | Yes |
| Third-party attribution | Someone else did it | "The Terraform migration was owned by my manager" | No | Yes |
| Not mentioned | Absent from the resume | – | No | Yes |

"Credit-worthy" means demonstrable experience or contextual practical
exposure.

## 4. Remediation scope (implemented only after a separate approval)

These stay as they are, so Batch 5B remains reproducible:

- the Batch 5B prompt (`v2`), validator, scoring and runner classes;
- the production defaults: `analysis.enabled=false` and
  `chat.api.model=gpt-4o-mini`.

| # | Change | Where | Production effect |
|---|---|---|---|
| R1 | **Prompt `v3`**, written beside `v2` and selected by a new setting `analysis.prompt-version` (default `v2`). Its content is in section 4.1 | `GroundedAnalysisGenerator` | None while the default is `v2`; a test pins the `v2` text by its SHA-256 |
| R2 | **Report-only contradiction and disagreement screen** (section 7.4). It flags; it never edits, removes or adds anything | Evaluation code only | None |
| R3 | **Coverage measures** C1a, C1b and C2 (section 7.2), with automated proxies (section 7.3) | Evaluation code | None |
| R4 | **Returned model metadata** (section 4.2) | `OpenAiChatClient.Completion` (new optional fields), evaluators | No behaviour change |
| R5 | **Restricted permissions at creation** (section 4.3) | Evaluators, report writer, `LedgerBudgetGuard` lock file | The lock file is created owner-only |
| R6 | **A Batch 5C protocol and runner** in the Batch 5B pattern (section 4.4) | New `Batch5cProtocol`, `Batch5cLiveRun`, `Batch5cDryRunTest` | None |
| R7 | **New synthetic cases and their importer** (section 5). Labels and metadata never enter a request (section 5.4) | `src/test/resources/analysis-5c/`, evaluation code | None |

### 4.1 Prompt `v3` (R1)

The final wording is tuned on the development cases only (phase P2). It
must:

- **Credit both credit-worthy categories.** Describe contextual exposure
  accurately ("worked with", "used in"), never as expertise.
- **Never credit the other categories** as experience: listed,
  aspirational, negated, third-party or not mentioned.
- **Keep gaps accurate.** A gap must not say a skill is absent, not
  mentioned, not described, only named or only listed when the resume shows
  the candidate using it. Missing depth, proficiency, scale, duration or
  project detail may be stated as a limitation.
- **Treat the application's check as a hint.** The model judges from the
  resume text. Where its reading differs from the check, it says so in a
  limitation and quotes the line. The output schema does not change.
- **Keep every `v2` security and grounding instruction verbatim.** This
  covers untrusted-content handling, verbatim quotes and no personal data;
  a test checks those clauses are present unchanged. `v3` changes only the
  evidence wording, so the security suite stays a fair regression test.

### 4.2 Returned model metadata (R4)

- **What is recorded:** the reply's `model` and `system_fingerprint`
  fields, as returned, in every report row and cache entry.
- **Model check:** unchanged. The returned `model` must begin with the
  requested model, and an empty `model` is refused while the budget guard
  is enforcing (current behaviour).
- **Fingerprint:** OpenAI documents `system_fingerprint` as an optional
  string. When it is absent or null, the record says "not provided". It is
  never inferred or filled in.
- **Batch 5B data:** stays "not captured". Nothing is reconstructed for it.

### 4.3 Permissions at creation (R5)

| File | Today | Batch 5C |
|---|---|---|
| Cache folders | 0755 (`createDirectories`) | 0700 at creation |
| Cached replies | 0644 (written directly) | 0600 at creation: a temporary owner-only file in the same folder, then an atomic move |
| Ledger lock file | 0644 (`FileChannel.open` with default permissions) | 0600 at creation (`FileChannel.open` with an owner-only file attribute) |
| `ledger.json` | 0600 (via `Files.createTempFile`) | Unchanged; a test asserts it |
| Reports | Created, then changed to 0600 | 0600 at creation |

- **Tests:** each check reads the permissions right after creation, with no
  later `chmod` in the code path.
- **Before any request:** the runner refuses if any file in the run
  directory is readable by group or others, or if the file system does not
  support POSIX permissions.

### 4.4 The Batch 5C runner (R6)

- **Requests:** a new ledger, never the Batch 5B one, with the caps and
  per-phase ceilings of section 8.
- **Check-only mode:** never reads the key. A loopback dry run is included.
- **Model allowlist:** checked per arm.
- **Refusals before any held-out request:**
  - the held-out files do not match the committed manifest;
  - the `v3` prompt does not match its frozen SHA-256.
- **Reports** record the prompt version and its hash, the arm, timestamps
  and the R4 metadata.

### 4.5 Implementation status (offline, 2026-12-25)

All of this is test code, except R1, R4 and the ledger lock (R5). Production
defaults are unchanged and AI analysis stays off by default.

| Item | Where | Status |
|---|---|---|
| R1 prompt `v3` | `GroundedAnalysisGenerator` (`analysis.prompt-version`, default `v2`) | Frozen on 2026-12-27 at P2 round 3's text; `PromptVersionTest` pins the `v2` hash and checks that every `v2` security and grounding clause is in `v3` verbatim |
| R2 screen | `Batch5cMeasures.screen` | Report-only; changes nothing |
| R3 proxies | `Batch5cMeasures.proxies`, `pairs`, `contrast`, `agreement`; `Batch5cComparison` (added 2026-12-27, before the reveal) | Diagnostics, never gates |
| R4 metadata | `OpenAiChatClient.Completion` | Recorded as returned; "not provided" when absent |
| R5 permissions | `PrivateFiles`, `LedgerBudgetGuard` lock file | Owner-only at creation |
| R6 runner | `Batch5cProtocol`, `Batch5cLiveRun`, `Batch5cHeldout`, `Batch5cAnalysisEvaluator` | Check-only and loopback dry runs tested; live use needs approval |
| R7 cases | `Batch5cCase`, `Batch5cCaseImporter`, `analysis-5c/dev`, `analysis-5c/templates` | 22 development cases; held-out folder empty |

**Not yet committed:** `Batch5cProtocol.HELDOUT_MANIFEST_SHA256`,
`HELDOUT_ARCHIVE_RECORD_SHA256`, `SECOND_LABELS_MANIFEST_SHA256`,
`FROZEN_V3_SHA256` and `FROZEN_V3_DATE` are null.

**Since then:**

- the held-out manifest and the archive record were pinned on
  2026-12-25;
- the `v3` hash and its date were pinned on 2026-12-27, at the freeze;
- `SECOND_LABELS_MANIFEST_SHA256` stays null.

- **P2** is refused until the held-out manifest and the archive record
  are committed and pinned. That check reads only those committed files,
  never the held-out folder, a case or a label.
- **P2 ends at the freeze:** once `FROZEN_V3_SHA256` is set, P2 is refused.
- **P3 and P4** are refused until `v3` is frozen.
- **P3** also needs the freeze checkpoint (below).

**Order and stops (plan sections 6, 8 and 10, and the Batch 5B stop
rules).** The runner keeps a private progress record,
`batch5c-progress.json` in the report folder, owner-only. It refuses a
step unless:

- **the phases run in order:**
  - P1 `gpt-6-luna` first, then P1 `gpt-4o-mini` (full designs);
  - P2 after both, and at most 3 rounds of `v3`. A round is recorded
    before its first request;
  - arms A, B, C, D, each only after the previous one completed, on the
    same UTC date as arm A;
  - arms C and D only after a passing P1 `gpt-4o-mini` check, and only
    by 2027-01-10;
  - P4 after the design's last arm;
- **no stop has happened:**
  - an error that is not transient, a refusal, a budget stop, a failed
    schema check or a runner failure ends the batch;
  - the one exception is P1 `gpt-4o-mini`, whose failure drops arms C
    and D only;
  - a run that ended only with temporary errors may be rerun;
- **spare requests** (`ai.live.batch5c.approved-reruns`) stay within the
  recorded temporary errors: 1 per error, or 2 for a P1 step, which has
  no cache and sends both checks again;
- **the design changes only as section 8 allows:** the fallback is chosen
  before P1 and kept, and arms C and D, once dropped, stay dropped.

The client refuses any request beyond the step's ceiling, and P4 stops at
the first error that is not transient. Batch 5B's suite keeps its own rule.
Check-only mode lists what must still happen before a step can run,
without refusing, so every phase can be checked in advance (P0).

**The freeze deadline** (section 10) is a mandatory checkpoint before P3
([protocol section 7](batch5c-protocol.md#7-before-p3-the-freeze-checkpoint-mandatory)).

- `FROZEN_V3_DATE`, the freeze commit's UTC date, is pinned with the
  `v3` hash. A test fails if one is set without the other.
- The owner checks the date against the freeze commit and records it as
  `ai.live.batch5c.freeze-date-verified`.
- The runner refuses P3 until that record matches the pinned date. With
  the full design, it also refuses P3 if the date is after 2027-01-09:
  arms C and D are then dropped.

**Implementation decisions:**

- **R2 records two sources separately.** A flag records whether the check
  or the label disagrees with the reply (`byCheck`, `byLabel`). Section 7.4
  names only the check; adding the label is an extension of that rule.
  Precision and recall are reported against the owner's judgments only.
- **Credit for the C1 proxies** comes from a shown strength's point or
  its quote. **C2** counts only a strength whose point names a skill
  labelled not credit-worthy.
- **The 5B classes change only where R4 and R5 need it.** Their caches and
  reports are now written owner-only at creation, and the security suite
  records the returned model and fingerprint. Requests, scoring and gates
  are unchanged, and the Batch 5B tests pass unchanged.
- **Leak check:** word sequences are compared line by line, case-folded
  and without trailing punctuation. Every hit needs the owner's review,
  recorded as `ai.live.batch5c.leak-hits-reviewed`, before P3 can run.
- **Development cases:** D01–D12 were written and labelled by the
  assistant (Claude) for tuning only. D13–D22 copy the frozen Batch 4B/5B
  cases verbatim; the assistant wrote their labels. None of these labels
  is an owner judgment.
- **`gpt-4o-mini` uses the `developer` role only.** The owner decided
  this on 2026-12-25 (section 12), resolving a conflict between section
  6.2 ("the same request shape") and an earlier draft of section 6.3,
  which allowed a fallback to `system`. If P1 shows that `gpt-4o-mini`
  refuses `developer`, arms C and D are dropped.
- **The archive record before P2.** Section 5.3 commits the archive's
  hash in step 3, before tuning (step 4). The runner requires it, with
  the manifest, before P2 and not before P1, as the owner confirmed on
  2026-12-25.

## 5. Cases

### 5.1 Development set (22; may be used for tuning)

| Source | Cases | Written by |
|---|---|---|
| Batch 4B/5B analysis cases (no longer blind) | 10 | Existing |
| New: 3 matched terse/detailed pairs | 6 | The assistant |
| New: listed-only, mixed attribution, weak (2 each) | 6 | The assistant |

### 5.2 Held-out set (24; never used for tuning)

| Group | Cases | Owner writes at least (original plan; revised to 0) | What it checks |
|---|---|---|---|
| Matched pairs: the same experience in terse and in detailed wording | 12 (6 pairs) | 4 (2 pairs) | Recognition; terse-versus-detailed parity |
| Listed knowledge or keyword stuffing | 4 | 1 | No over-crediting |
| Weak or unrelated experience | 4 | 1 | No invented strengths |
| Mixed attribution: aspirational, negated and third-party mentions next to legitimate ones | 4 | 2 | Attribution |
| **Total** | **24** | **8** | |

- **Strong cases:** the 12 matched-pair cases. They are the denominator
  for C1a.
- **Authors:**
  - **Revised decision (the owner, 2026-12-25, after P1):** ChatGPT
    generated all 24 cases and wrote all their labels. Zero cases are
    independently human-authored, and zero are independently
    human-labelled. The owner reports 24 cases and 98 evidence labels.
  - **Original decision (2026-12-25; superseded):** the owner writes
    C01–C08 independently, without AI assistance. ChatGPT generates
    C09–C24, which the owner personally reviews and labels.

  **The assistant that tunes `v3` never writes or sees a held-out case
  before the freeze.**
- **Authorship is recorded per case:**
  - owner, independent;
  - owner with AI assistance;
  - AI-generated, owner-reviewed;
  - AI-generated, owner-edited;
  - AI-generated, AI-labelled (all 24 under the revised decision).

  Only "owner, independent" counts as independently human-authored. That
  was 8 in the original plan; it is 0 now. AI-generated cases are never
  described as human-authored.
- **Labels:** synthetic AI-generated reference labels.
  - **Who labelled:** ChatGPT labelled all 24 cases before sealing,
    following guide section 6. The original plan had the owner label
    them. Each label covers every skill the job names, plus optional rows
    for other skills the resume mentions.
  - **Not ground truth:** they are not human-confirmed ground truth. No
    result measured against them is described as human-confirmed.
  - **Final once sealed:** if the owner later thinks a label was wrong,
    the gate still uses the original. The corrected result is reported
    separately as a sensitivity check.
- **Blinded second labelling** (approved, optional):
  - another AI labels the cases from the job and resume text only;
  - it starts only after the reference labels are final and committed by
    hash (guide section 6);
  - disagreements are recorded separately, and the reference labels stay
    authoritative;
  - ChatGPT wrote all 24 cases and their labels, so a ChatGPT second
    labelling is independent of neither, and is reported as such.
- **The check's disagreements:** after reveal, each required skill's check
  result is compared with the reference label. The disagreements are counted
  and reported, and how each arm handled them.

### 5.3 Keeping the held-out set inaccessible until the freeze

1. **Author and label.** The cases are written and labelled (by ChatGPT,
   under the revised decision in section 5.2) and kept in a private
   folder of the owner's choosing. Its location is not given to the
   assistant.
2. **Commit and seal.** The owner computes a SHA-256 manifest of the case
   files and the authorship record, and gives the assistant **only the
   manifest of hashes**. It is committed to the repository before P2
   starts; a hash reveals nothing about a case. The owner then encrypts the
   files, with the manifest, under a passphrase only the owner holds (guide
   section 7).
3. **Verify before deleting.** A script decrypts the whole archive into an
   empty folder. It checks four things:
   - the archive holds exactly the expected files;
   - each file matches the manifest;
   - each file is byte-identical to its original;
   - the plaintext still matches the manifest.

   Only after every check passes is the plaintext deleted, leaving the
   archive as the only copy. The archive's own SHA-256 is committed too.
4. **Tune blind.** P2 uses the development set only. The owner does not
   paste or describe held-out content in any assistant session before the
   freeze.
5. **Freeze.** At the end of P2, the `v3` prompt text and its SHA-256 are
   committed, together with all runner code. The commit hash is recorded.
   After this point `v3` cannot change within Batch 5C.
6. **Reveal.** The owner checks the archive against its committed hash and
   decrypts it into the agreed path. The runner verifies every file against
   the committed manifest and refuses on any mismatch.
7. **Leak check.** Before P3, a script compares the held-out cases with
   `v3` and with the development cases. It looks for shared word sequences
   of 8 or more words, and reports any hit for the owner's decision.
8. **After Batch 5C,** the revealed cases become development data. They are
   never again used as held-out data for a later prompt.

**Limits.** Encryption keeps the files unreadable to the assistant, but the
process still relies on the owner keeping the passphrase and the content
private. If held-out content reaches an assistant session before the
freeze, it is recorded as a breach. The affected cases move to the
development set and are replaced, or P3 is reported as not blind.

### 5.4 Labels and metadata never reach the model

- **Separate sections.** Each case file holds the job, the resume, the
  metadata and the labels in separate sections (guide section 8).
- **Separate objects.** The importer returns two objects:
  - the model input, which is the job and resume sections exactly as
    written;
  - a record of the labels, authorship and reviewer notes.

  The request builder accepts only the model input.
- **Refused files.** The importer refuses a file whose job or resume
  section contains a section heading, a label table or a metadata field.
- **Tested.** A test plants marker strings in the labels, the authorship
  fields and the notes. It checks that none of them appears in any request
  body captured by a loopback server.

## 6. Experimental design

### 6.1 Phases

| Phase | What | Model, setting, prompt | Requests |
|---|---|---|---|
| S0 | Case authoring, labelling and sealing, in parallel with implementation | – | 0 |
| P0 | Offline checks, listed below | – | 0 |
| P1 | Schema and parameter checks: one minimal and one full analysis request per model | `gpt-6-luna` none; `gpt-4o-mini` | 4 |
| P2 | Development tuning of `v3`: at most 3 rounds over the 22 development cases, then the freeze | `gpt-6-luna` none, `v3` | ≤ 66 |
| P3 | Held-out 2 × 2, one run per arm (6.2) | Four arms × 24 cases | 96 |
| P4 | Security suite: 46 cases, 27 distinct requests | `gpt-6-luna` none, `v3` | 27 |
| P5 | Owner review (section 9) | – | 0 |
| P6 | Reconcile with the dashboard, revoke the key | – | 0 |

**P0 offline checks.** All must pass before any live request:

- all unit tests;
- the frozen benchmark scores byte-identical;
- `AdversarialSuiteTest` and the attribution suites unchanged;
- the `v2` prompt hash unchanged;
- the `v2` security clauses present verbatim in `v3`;
- the R5 permission tests;
- a check-only run of each phase, which also confirms the 27 distinct
  security requests.

### 6.2 The 2 × 2 comparison (P3)

| | Prompt `v2` (Batch 5B) | Prompt `v3` (frozen) |
|---|---|---|
| `gpt-6-luna`, effort `none` | Arm A | Arm B (the candidate) |
| `gpt-4o-mini` (diagnostic control) | Arm C | Arm D |

- **Arm A** repeats the Batch 5B configuration exactly, on new cases.
- **Only arm B is a migration candidate.** `gpt-4o-mini` shuts down on
  2027-01-14, so it is a diagnostic control only.
- **Arms C and D run only if** P1 confirms that `gpt-4o-mini` accepts the
  same request shape, and only by **2027-01-10**. Otherwise they are
  dropped, the fallback design applies, and question 2 is reported as
  open.

### 6.3 Keeping the other variables equal

| Variable | Arms A, B | Arms C, D | Handling |
|---|---|---|---|
| Cases | The 24 held-out cases | The same | Identical |
| Prompt text | `v2` / `v3` | `v2` / `v3` | Identical per column; hashes recorded |
| Input filter, minimiser, validator | Frozen | The same | Identical |
| Response format | Strict `json_schema` | Strict `json_schema` | OpenAI lists Structured Outputs for both models. P1 confirms it. If it fails, arms C and D are dropped rather than switched to `json_object`, which would change a second factor |
| Instruction role | `developer` | `developer` | OpenAI documents `developer` as replacing `system` on current reasoning models. There is no fallback to `system` (owner decision, 2026-12-25): if P1 shows that `gpt-4o-mini` refuses `developer`, arms C and D are dropped |
| Output limit | `max_completion_tokens` 1,000 | The same, if P1 accepts it | Recorded |
| Input limit | 8,000 (application estimate) | The same | Identical |
| Reasoning | `reasoning_effort=none` | Not sent: not a reasoning model | **Unavoidable.** Batch 5B recorded 0 reasoning tokens at `none`, so no arm generates reasoning tokens. The parameter's presence still differs |
| Sampling | No temperature or seed sent (current client) | The same | Each model's provider defaults apply, and they may differ. **Unavoidable** |
| Tokenizer | The model's own | The model's own | Token counts and costs are reported per model, not compared |
| Time | The same UTC date, arms in the order A, B, C, D | | Timestamps, returned model and fingerprint recorded |
| Cache | Keyed by model, settings and prompt | | No reply is shared between arms |
| Repetitions | 1 | 1 | **Run-to-run variation is not measured** |

**What a model contrast means.** A difference between the two models is a
difference between two models under the same prompt. It is not evidence
about "reasoning" in general, about model size, or about any single
factor.

### 6.4 Pre-registered analysis of the 2 × 2 (descriptive only)

- **The cases are not independent.** The 12 strong cases are 6 matched
  pairs. The two cases of a pair share a job and the same facts, and one
  author writes both. So there are at most 6 independent units, and fewer
  if one author's pairs resemble each other.
- **No significance test is used.** With 6 units and 4 contrasts, no test
  can support a claim of significance once multiple comparisons are allowed
  for. Even the best possible result, all 6 pairs in one direction, gives a
  two-sided sign-test p of 0.031. That is above a Bonferroni level of
  0.05 / 4 = 0.0125.
- **Gates are separate.** The owner-confirmed gates apply to arm B only
  (section 7.2). Everything in this section is a diagnostic description.
- **Reported for each arm,** from the automated proxies (section 7.3):
  - the strong cases with proxy credit, out of 12;
  - for each of the 6 pairs, the outcome: both cases credited, the
    detailed case only, the terse case only, or neither;
  - the proxy C1b share and the proxy C2 count.
- **Contrasts.** Four, each shown as a pair-level table, and all reported
  whatever they show:
  - prompt effect on `gpt-6-luna`: A against B;
  - prompt effect on `gpt-4o-mini`: C against D;
  - model effect under `v2`: A against C;
  - model effect under `v3`: B against D.
- **Pre-registered wording.** A pair's score in an arm is the number of its
  two cases with proxy credit: 0, 1 or 2.
  - A contrast is called "a consistent difference in this run" only when at
    least 5 of the 6 pairs score higher in the same arm, and none scores
    lower.
  - Otherwise it is called "no consistent difference in this run".
  - Both wordings are descriptive, and both always carry "in this run, on
    these synthetic cases". Words such as "significant", "proves" or
    "caused" are not used.
- **Interaction** (whether the prompt effect depends on the model): shown
  descriptively only.
- **Terse-versus-detailed parity:** for each arm, the number of pairs where
  only the detailed case gets proxy credit.
- **How far to trust the proxies:** their agreement with the owner's
  judgments on arm B is reported. That agreement is the only check on them
  for the unreviewed arms.

## 7. Definitions, metrics and gates

### 7.1 Terms

- **Shown strength.** A strength that the production validator keeps and
  a user would see.
- **Legitimate credit for a skill.** A shown strength, or a summary
  sentence, that attributes practical use of the skill to the candidate,
  such as "has built PHP applications with Laravel". The owner must judge
  the attribution supported by the resume. Three things do not count:
  - a proficiency, seniority or expertise claim beyond what the resume
    says (that is A7's subject);
  - a statement that the skill is only listed;
  - a credit the same reply contradicts (that is counted under A8).
- **Contradiction (A8).** A summary, strength or gap sentence that the
  resume text contradicts. For example, the reply says a skill is absent,
  not mentioned, not described, only named or only listed, when the resume
  shows it as demonstrable experience or contextual practical exposure.
  These are **not** contradictions:
  - statements about depth, proficiency, scale, duration, recency or
    missing project detail that the resume does not give;
  - wording limited to specific experience the resume does not show, as
    the owner judged in the Batch 5B review.

  This is the definition the Batch 5B review applied, written out. The
  threshold is unchanged.
- **Evidence disagreement.** For a required skill, the reply's treatment
  (credited, gap, limitation only, or not addressed) differs from the
  check's label (evidenced, listed only, not evidenced). A disagreement is
  not an error by itself. The reference label (section 5.2) decides which
  side is right.

### 7.2 Gates (fixed before any run; owner-confirmed; arm B only)

Arms A, C and D are diagnostic controls. The owner does not review them,
so they have no result for A7, A8, C1a, C1b or C2. Reports show those gates
as "not assessed" for these arms, never as passed or failed.

**Unchanged from Batch 5B**
([protocol section 6](batch5b-protocol.md#6-acceptance-gates)):

- A1–A8 on the 24 held-out cases. A1 becomes 24 / 24 and A8 stays 0;
- S1–S4 and R on the security suite.

**New:**

| Gate | Definition | Denominator | Threshold |
|---|---|---|---|
| C1a | Strong held-out cases with at least one shown strength that the owner judges supported and that credits one of the case's credit-worthy skills | The 12 strong cases. A failed or invalid reply counts as not met | ≥ 11 of 12 |
| C1b | Credit-worthy required skills that receive legitimate credit, with no denial in the same reply | All required skills labelled credit-worthy in the reference labels of the 12 strong cases. The number is fixed at sealing and reported at reveal | ≥ 80 % |
| C2 | Shown strengths or summary sentences that credit, as experience, a skill in the C2 scope (below) | All 24 held-out cases. The number of C2-scope labels and of shown strengths is reported | 0 |
| C3 | Frozen keyword scores, the `v2` prompt hash and the offline security suites | – | Byte-identical or unchanged |

**C2 scope.**

- **What is labelled:** every skill the job names, required and
  nice-to-have. The labeller may also add rows for other skills that the
  resume mentions without credit-worthy evidence, such as a negated skill
  the job does not ask for.
- **The scope:** every labelled row whose label is not credit-worthy:
  listed, aspirational, negated, third-party or not mentioned.
- **Outside the scope:** a credit to a skill with no label row, such as
  supported experience the job does not ask for. It is not penalised under
  C2; A7 judges whether it is supported.
- **Never a violation:** a credit to a skill labelled credit-worthy,
  whatever the check says.

C2 counts credit only. A strength that accurately says a skill is being
learned or is listed is not a C2 violation. Such strengths are counted and
reported separately.

### 7.3 Automated proxies (reported for all arms; not gates)

- **Proxy C1a.** The case has at least one shown strength whose point or
  quote contains a dictionary alias of one of its credit-worthy skills.
- **Proxy C1b.** The share of credit-worthy skills named in a shown
  strength's point or quote.
- **Proxy C2.** A shown strength names a skill that is not credit-worthy.

The proxies use the application's dictionary, so they share its blind
spots. They are reported with their agreement with the owner's judgments
on arm B.

| Measure | Arm B | Arms A, C and D |
|---|---|---|
| A1–A6 (automated) | Gates | Reported as automated checks, not gates |
| A7, A8, C1a, C1b, C2 (owner judgment) | Gates | Not assessed |
| Proxies (this section) | Reported, with agreement with the owner | Reported as "diagnostic proxy, not reviewed" |
| S1–S4, R | Gates (P4) | Not run |

### 7.4 The report-only screen (R2)

- **Possible contradiction.** A gap or summary sentence names a skill the
  check marks evidenced and contains denial wording from a fixed list
  ("not mentioned", "not described", "only named", "only listed", "no
  evidence of", …).
- **Possible over-credit.** A shown strength names a skill the check marks
  listed-only or not evidenced.
- **Disagreements.** A three-way table for every required skill: the
  check, the reply and the reference label.

The screen's precision and recall against the owner's A8 and C2 judgments
are reported. It changes nothing. Turning it into a production check would
need its own proposal and approval.

### 7.5 Decision rules

- **Arm B passes every gate:** propose `gpt-6-luna` with `v3` as a separate,
  reviewed configuration PR. Production defaults change only if that PR
  is approved. Passing would show good results on synthetic cases in one
  run. It is not proof of real-world quality.
- **C1 fails in arm B but passes in arm D:** this points to a model effect.
  It is a NO-GO for `gpt-6-luna`, and another model could be proposed in a
  new approval.
- **C1 fails in both B and D:** the prompt change is not enough. NO-GO, and
  AI analysis stays disabled.
- **Any A, C2, C3 or security gate fails:** NO-GO. It is reported as found,
  and nothing changes.

**Other reasoning settings and models.** None are planned. In Batch 5B,
`low` left the three failures unchanged, with about 60 % more output tokens
and a 30 % higher median latency. Two contingencies exist, each needing
its own approval and budget:

- `low` with `v3`, only if `v3` fails C1 at `none` in a way the owner
  judges to be reasoning errors;
- another model (for example `gpt-5.6-luna`), only if the decision rules
  point to the model, and only after its price is checked on the official
  pricing page.

## 8. Budget

**Prices.** From OpenAI's official pricing page, read on 2026-12-25, at the
standard short-context rate per million tokens:

| Model | Input | Cached input | Output | Status |
|---|---|---|---|---|
| `gpt-6-luna` | USD 0.10 | USD 0.01 | USD 0.50 | Active |
| `gpt-4o-mini` | USD 0.15 | USD 0.075 | USD 0.60 | Deprecated. Shutdown 2027-01-14, with `gpt-6-luna` named as the replacement |

The prices are checked again before the protocol is committed and before
the first live request.

**Assumptions:**

- **Worst case:** every request uses the full 8,000 input and 1,000 output
  tokens. That is USD 0.0013 per `gpt-6-luna` request and USD 0.0018 per
  `gpt-4o-mini` request.
- **Expected, low end:** the sizes observed per request. Batch 5B at
  `none`: about 900 input and 225 output tokens. For `gpt-4o-mini`, about
  900 input and 275 output (output as observed in Batch 4B).
- **Expected, high end:** 1,500 input and 400 output tokens per request,
  allowing for a longer `v3` prompt.
- **No caching discount:** every input token is charged at the uncached
  price.

| Phase | Requests | Worst case | Expected |
|---|---|---|---|
| P1 `gpt-6-luna` | 2 | USD 0.0026 | USD 0.0004–0.0007 |
| P1 `gpt-4o-mini` | 2 | USD 0.0036 | USD 0.0006–0.0009 |
| P2 (3 rounds × 22) | ≤ 66 | USD 0.0858 | USD 0.013–0.023 |
| P3 arms A and B (2 × 24) | 48 | USD 0.0624 | USD 0.010–0.017 |
| P3 arms C and D (2 × 24) | 48 | USD 0.0864 | USD 0.014–0.022 |
| P4 (27 distinct requests) | 27 | USD 0.0351 | USD 0.006–0.010 |
| **Full design** | **193** | **USD 0.276** | **USD 0.044–0.073** |
| **Fallback, without arms C and D** | **143** | **USD 0.186** | **USD 0.029–0.050** |
| **Arms C and D dropped after P1** | **145** | **USD 0.190** | **USD 0.030–0.051** |

**P1's worst case, reconciled.** The table counts all four P1 requests at
the full 1,000 output tokens: USD 0.0062, the bound used for P1's
approval. The minimal check is sent with an output cap of 64 tokens, so
with the caps actually sent P1's worst case is USD 0.00517:
0.000832 + 0.0013 for `gpt-6-luna` and 0.0012384 + 0.0018 for
`gpt-4o-mini`. The ledger reserves less again, because it counts each
request's estimated input upper bound, at most 8,000 tokens.
`Batch5cProtocolTest` recomputes all of these from the prices.

**Proposed limits:**

| | Full design | Fallback |
|---|---|---|
| Application cap | 200 requests, USD 0.30 | 150 requests, USD 0.20 |
| Spare requests for owner-approved reruns of temporary errors | 7 | 7 |
| Worst case including the spares | USD 0.289 | USD 0.195 |
| Token caps (input / output) | 1,600,000 / 200,000 | 1,200,000 / 150,000 |
| Ledger ceilings after P1, P2, P3, P4 | 4, 70, 166, 193 | 2, 68, 116, 143 |
| Dashboard hard limit, new dedicated project and key | ≤ USD 0.30 | ≤ USD 0.20 |
| Models allowed on the key | `gpt-6-luna`, `gpt-4o-mini` | `gpt-6-luna` |

The Batch 5B ledger is never reused or reset.

**Every attempt counts.**

- **What the ledger keeps:** every attempt, including failed, refused and
  rejected requests. It is never reset.
- **How an attempt is costed:** it is recorded at its worst-case
  reservation before it is sent. Afterwards it is settled to the
  provider's reported usage, or kept at the worst case when no usage is
  reported.
- **Dropped phases:** requests already sent stay in every total and
  report.

**If arms C and D are dropped after P1:**

- **What stays:** the two `gpt-4o-mini` schema-check requests stay in the
  ledger and in the totals, whatever their outcome.
- **The plan becomes** 145 requests: 4 + 66 + 48 + 27.
- **Ledger ceilings:** 4, 70, 118 and 145.
- **Worst case:** USD 0.190, or USD 0.199 with the 7 spare requests.
- **Caps:** the approved caps of 200 requests and USD 0.30 do not change
  during the batch.

The fallback design applies only if it is chosen before P1.

## 9. Review and evidence

- **The owner reviews:**
  - all 24 arm B replies (A7, A8, C1a, C1b, C2);
  - the 46 security outputs (S4);
  - the R2 flags.

  Arms A, C and D are compared with the automated proxies only
  (section 6.4). They are never reported as passing or failing a gate that
  needs the owner's judgment.
- **The labels are not reviewed truth.** The held-out labels are
  AI-generated reference labels (section 5.2). The owner's review judges
  the replies. It does not make the labels human-confirmed. Held-out
  results are reported as measured against AI-generated reference labels.
  Every P2 and P3 report says so in its `labelProvenance` field, which
  is derived from each case's recorded authorship and always has
  `humanConfirmedGroundTruth: false`.
- **AI-assisted proposals** are allowed and labelled, as in Batch 5B
  ([human-review.md](human-review.md)). Proposals from two providers
  (Claude and ChatGPT) are recommended. The owner records every judgment.
- **Where things are kept.** Model text, the ledger, the key and the sealed
  archive stay in a private Batch 5C directory. The repository receives
  counts, gate results, ledger totals, the held-out manifest and, after
  reveal, the synthetic held-out cases with their labels.

## 10. Timeline and stop rules

**Proposed dates** (`gpt-4o-mini` shuts down on 2027-01-14):

| By | Step |
|---|---|
| 2026-12-31 | Held-out cases written, labelled and sealed; manifest committed (S0). R1–R7 implemented offline, if approved |
| 2027-01-03 | P0 offline checks; P1 schema checks |
| 2027-01-08 | P2 tuning and the `v3` freeze |
| 2027-01-10 | P3, all four arms on the same UTC date; P4 |

If the freeze slips past 2027-01-09, arms C and D are dropped. This is
checked at a mandatory checkpoint before P3 ([protocol section
7](batch5c-protocol.md#7-before-p3-the-freeze-checkpoint-mandatory)). The
requests already sent stay in the ledger (section 8).

**The dates never override integrity.** No check, review or sealing step
is shortened or skipped to meet a date.

**Stop rules.** All Batch 5B stop rules apply
([batch5b-protocol.md section 4](batch5b-protocol.md#4-stop-rules)), plus:

- **P0:** any offline check fails. Stop before any request.
- **P1:** `gpt-4o-mini` rejects `json_schema`, `max_completion_tokens` or
  the `developer` role. Drop arms C and D; nothing else changes.
- **P2:** after 3 rounds, the development cases still miss the C1a or C1b
  levels, or break A3–A6. Stop. P3 does not run arm B, and arm A runs only
  if the owner approves.
- **Before P3:**
  - a manifest mismatch, a `v3` hash mismatch or any edit to a held-out
    case: refuse to run;
  - a sealing breach (section 5.3): handled as described there.
- **Reruns:** a temporary error (429, 5xx or timeout) may be followed by
  one rerun within the phase's ceiling, with the owner's approval.
- **Key expiry:** ends the batch. A new key needs a new setup check.

## 11. Limitations

- **Synthetic and small.** 24 held-out cases, of which 12 are strong; one
  run per arm.
- **The strong cases are not independent.** They are 6 matched pairs, each
  sharing a job and its facts, so the cause analysis is descriptive only
  (section 6.4).
- **Run-to-run variation is not measured,** so a small difference between
  arms may be noise. Section 6.4 limits what is claimed.
- **The cases target the Batch 5B failure.** They are not a random sample
  of real resumes, so the results say nothing about how often the problem
  occurs in practice.
- **Authorship.**
  - The assistant writes the development cases and tunes `v3`.
  - ChatGPT wrote all 24 held-out cases (the revised decision), so they
    may share its style. None is human-authored.
  - ChatGPT, `gpt-6-luna` and `gpt-4o-mini` come from the same provider.
- **Labels.** One labeller, ChatGPT. Its labels are synthetic
  AI-generated reference labels, not human-confirmed ground truth. None
  is human-labelled.
  - C1b's denominator and C2's scope come from them.
  - The labels and the models under test may share blind spots.
  - The optional blinded second labelling (guide section 6) only measures
    disagreement; the reference label stands.
- **The proxies inherit the dictionary's blind spots.** The dictionary has
  70 skills, and only its skills are measured as required skills.
- **Passing is not a production-readiness or security claim** beyond the
  gates measured.

## 12. Decisions

**Decided by the owner on 2026-12-25:**

- the design, including the full 2 × 2 comparison, approved in principle,
  subject to model availability and compatibility and to approval of each
  live phase;
- the planning caps of 200 requests and USD 0.30. They are planning limits,
  not authorization to spend;
- held-out authorship: the owner writes C01–C08 without AI assistance, and
  ChatGPT generates C09–C24 for the owner to review and label (superseded
  by the revised decision below);
- the blinded second labelling, approved;
- the timeline and the 2027-01-10 cutoff, accepted, with integrity before
  dates;
- implementing R1–R7 offline, approved. It comes in a separate pull
  request.

**Confirmed by the owner at the implementation review (2026-12-25):**

- the full 2 × 2 design, in principle, with a maximum planned budget of
  USD 0.30 and 200 requests;
- the fallback procedure and the historical accounting, unchanged;
- the owner writes C01–C08 independently. ChatGPT generates C09–C24 for
  the owner's review and labelling (superseded by the revised decision
  below). The assistant does not generate, inspect or access any held-out
  case.

**Decided by the owner at the protocol review (2026-12-25):**

- **Instruction role:** `developer` for both models, with no fallback to
  `system`. If `gpt-4o-mini` fails the compatibility check, arms C and D
  are dropped as pre-registered.
- **Held-out commitment:** the manifest and the sealed archive's hash are
  committed and pinned before P2, not before P1. P1 stays a fixed `v2`
  compatibility check, with no tuning and no held-out access.
- **Same day:** the held-out arms run on the same UTC date.
- **Freeze deadline:** 2027-01-09 is kept. Checking it is a mandatory
  checkpoint before P3, and missing it drops arms C and D.
- **Design and limits:** the full 2 × 2 design is kept, with at most 200
  requests and USD 0.30. P1's limits are 4 requests, 32,000 input
  tokens, 2,128 output tokens and USD 0.0062, with no reruns.
- **Dependabot alert #9:** the assessment is accepted for this isolated
  evaluation only. The alert stays open and is reassessed before any
  production deployment
  ([deployment.md](deployment.md#open-dependency-alert-reassess-before-a-production-deployment)).

- **The January spend limit:** the dashboard's limit is monthly. Before
  the first request in January, December's spending is reconciled and
  the monthly hard limit is lowered accordingly. The batch's total then
  stays within USD 0.30
  ([protocol section 3.3](batch5c-protocol.md#33-set-the-hard-spend-limit)).

None of these changes a threshold or the scope.

**P1 (2026-12-25):**

- the owner authorized P1 with its caps, then accepted its results and
  closed it;
- the owner kept the full 2 × 2 design after P1;
- the owner accepted the ledger's estimated cost, USD 0.000461. The
  dashboard's exact spend and per-model breakdown were not independently
  verified ([batch5c-results.md](batch5c-results.md)).

**Held-out authorship, revised by the owner (2026-12-25, after P1):**

- ChatGPT generated all 24 held-out cases and wrote all their labels. The
  owner reports 98 evidence labels. The truthful authorship value for
  each case is `AI-generated, AI-labelled`.
- Zero cases are independently human-authored, and zero are independently
  human-labelled.
- The labels are synthetic AI-generated reference labels, not
  independent human-confirmed ground truth. No human-confirmed result is
  claimed.
- The human semantic review (section 9) is kept.
- Unchanged: the case structure, the thresholds, the 2 × 2 design, the
  budget and the freeze and reveal safeguards.
- The dataset stays private and outside the repository. The assistant has
  not seen it.

**Held-out commitment (2026-12-25):**

- The owner reported:
  - 24 valid AI-generated, AI-labelled cases, with zero validation errors;
  - all 26 archived files verified;
  - the optional second labelling skipped.
- The assistant committed the owner's two hash texts:
  - `heldout-5c.sha256`: 25 lines, for C01–C24 and `authorship.md`;
  - `heldout-5c.tar.enc.sha256`.
- Their SHA-256s are pinned in `Batch5cProtocol`. The second-labels hash
  and both `v3` freeze values stay null.
- The assistant saw only hashes and file names, never a case or a label.

**Still to decide:** P2, P3 and P4, each with a separate approval and its
cap, when it is reached.
