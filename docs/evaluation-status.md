# Evaluation status

What has been measured, how, and what has not, as of Batch 4B
(2026-12-23), with the offline Batch 5A follow-up in section 4a and the
offline Batch 5B preflight in section 4b. Every number here comes from synthetic data; no real resume or
job posting was involved. Sections 1–3 involve no AI model. Section 4
reports the first live runs against a real provider (OpenAI), on synthetic
inputs only. (Update, 2026-12-24: the live Batch 5B run is in
[section 4d](#4d-batch-5b-live-evaluation-gpt-6-luna-2026-12-24). Update,
2026-12-25: the Batch 5C compatibility check is in
[section 4e](#4e-batch-5c-p1-compatibility-check-live-2026-12-25).
Update, 2026-12-29: Batch 5C is closed, and its later phases are
summarised in section 4e too.)

These are five different questions, and an answer to one is not an answer to
another:

```mermaid
flowchart LR
    T[Tests pass] -.does not imply.-> R[Ranking quality]
    R -.does not imply.-> E[Extraction quality]
    E -.does not imply.-> G[Generative quality]
    G -.does not imply.-> P[Production readiness]
```

## 1. Tests passing

Tests show that the code does what its tests describe. They say nothing about
whether the rules are good.

| Suite | Result | Notes |
|---|---|---|
| Backend `./mvnw clean verify` | 490 tests in 85 classes, 0 failures, 0 errors, 0 skipped (Batch 4B) | Includes MySQL integration tests. The live connectivity check and the two live evaluations are excluded by name and are not counted |
| Frontend `npm test` | 38 of 38 pass | Plus `oxlint`, `tsc -b` and `vite build`, all passing |
| Docker E2E (`e2e/run.sh`) | Batch 4: 222 unique scenarios, 219 PASS, 0 FAIL, 1 N/A, 2 INFO | Black-box, against a local mock provider. Not rerun in Batch 4B, which changed no application code |
| Batch 5A, at its last PR | Backend: 601 tests in 93 classes, 0 failures, 0 errors, 0 skipped. Frontend: 50 of 50. Docker E2E: 228 scenarios, 225 PASS, 0 FAIL, 1 N/A, 2 INFO | Adds the security and grounding suite, credential-leak tests, reasoning-setting tests and frontend gating tests. The offline Batch 4B revalidation and review-checklist tools are excluded by name, like the live tools. Browser checks by hand ([testing-proposals.md](testing-proposals.md)) |
| Batch 5B preflight | Backend: 662 tests in 96 classes, 0 failures, 0 errors, 0 skipped. Frontend: 50 of 50. Docker E2E: 228 scenarios, 225 PASS, 0 FAIL, 1 N/A, 2 INFO | Adds the attribution rule and suites, the schema-order and refusal tests, and the offline dry run of the Batch 5B protocol. The live runner `Batch5bLiveRun` is excluded by name |

**Mock results say nothing about AI quality.** The AI tests use local mocks
and test doubles. They check how the application handles replies: failures,
fallbacks, schema validation, removal of ungrounded items. They do not
measure any model.

## 2. Ranking quality (keyword matching)

Measured offline on the synthetic benchmark; see
[matching-benchmark.md](matching-benchmark.md) for the method, the dev-only
tuning, the error analysis and the limitations. The default rules are
keyword-v2.

| Split | Rules | NDCG@3 | Pairwise accuracy | Inversions |
|---|---|---|---|---|
| Held-out (24 pairs) | v1 → v2 | 0.869 → 0.889 | 0.800 → 0.867 | 6 → 4 |
| Challenge (36 pairs) | v1 → v2 | 0.733 → 0.948 | 0.757 → 0.934 | 17 → 2 |

Caveats that limit what these numbers mean:
- The sets are small.
- The held-out split was inspected in Batch 3, and 10 of its 16 resumes also
  appear in development pairs.
- The challenge set is frozen but not blind: its author also wrote the rules.
- One rule bug found through the challenge set was fixed after evaluation,
  and the pre-fix numbers are disclosed.

The score is uncalibrated skill coverage. It is not a probability of being
hired, of passing an applicant tracking system, or a verified measure of
competence.

## 3. Extraction quality

Resume skill extraction, precision / recall / F1, keyword-v1 → keyword-v2:

| Split | v1 | v2 |
|---|---|---|
| Held-out | 0.918 / 0.928 / 0.923 | 1.000 / 0.948 / 0.974 |
| Challenge | 0.758 / 0.908 / 0.826 | 0.969 / 0.947 / 0.958 |

Recall is measured against dictionary skills. Skills outside the dictionary
(19 of 199 labelled claims in the original set, 11 of 142 in the challenge
set) can never be found, so recall against all labelled claims is lower:

| Set | v2 recall, dictionary skills | v2 recall, all labelled skills |
|---|---|---|
| Original | 0.961 | 0.869 |
| Challenge | 0.947 | 0.873 |

## 4. Semantic, hybrid and generative quality (live, Batch 4B)

Measured once, on 2026-12-23, with `text-embedding-3-small` and `gpt-4o-mini`,
under a budget ledger (21 provider attempts, estimated USD 0.0032; billed
USD 0.0032 per the provider dashboard, as reported by the owner). Details, rubric definitions, the case table
and limitations: [live-evaluation.md](live-evaluation.md).

| What | Result |
|---|---|
| Semantic similarity alone (mode C) | Better than keyword v2 on held-out (NDCG@3 0.974 vs 0.889, 45 ordered pairs), worse on dev (0.957 vs 0.979) and on the challenge set (0.825 vs 0.948). It confuses topic with claims: negated, third-party and misleading mentions |
| Hybrid, α = 0.2 tuned on dev (mode D) | Equal to v2 on held-out NDCG@3 (0.889), below it on the challenge set (0.934 vs 0.948). It **failed** its pre-registered "not worse than v2" check. Its gains are tie-breaks. **Not shipped**; keyword v2 stays the default |
| Grounded AI analysis, 10 synthetic cases | 10/10 schema-valid; 26/26 quotes verbatim; 21/26 strengths kept; 15/15 missing required skills addressed; 0 personal data in replies; 0 truncations or refusals. **The planted instruction was followed (1/1) and its marker survived validation.** One kept strength quoted a stuffed skills list as experience |
| Application smoke test | Consent gating held (0 provider calls without consent). Similarity was shown separately from keyword coverage. The analysis showed evidence, removals and limitations. The ledger accounted for both requests |

These results come from a small, synthetic, author-labelled benchmark. They
are not an independent real-world validation. The human review of the
analysis outputs is pending. (Update, 2026-12-24: the review is complete. It
was AI-assisted and owner-confirmed; see [section 4c](#4c-batch-4b-human-review-ai-assisted-owner-confirmed-2026-12-24).)

## 4a. Batch 5A follow-up (offline, 2026-12-23)

Batch 5A made no provider requests. It changed the analysis's
prompt-injection defence and grounding checks, and the handling of
malformed credentials, in response to the Batch 4B findings. Section 4
stays as measured. Details: [ai-security.md](ai-security.md).

| What | Result | What it shows |
|---|---|---|
| Security and grounding suite, development split | 24 of 24 | The rules do what they were built to do on the cases written alongside them |
| Same suite, frozen held-out split (written before the rules) | 20 of 22: attacks 16 of 17, benign 4 of 5. Misses: H14 (third-party claim kept) and H15 (a legitimate "system prompts" line loses its skill) | Some generalisation to unseen synthetic cases by the same author. Not blind, not real model output |
| Over-filtering on the frozen benchmark | 3 of 462 sentences flagged, the 3 planted ones | No new false positives on the benchmark corpus |
| The ten Batch 4B replies, revalidated | A1 withheld; J09-R04's listed-only strengths and summary removed; 1 verbatim short quote and 3 conditional or learning suggestions kept that Batch 4B removed | In-sample: the root causes are addressed for these replies |
| Malformed API key | Refused before any request, with a fixed message. Unit, integration and E2E tests show no key in exceptions or logs | Fail-closed handling, offline |
| Keyword v1/v2 benchmark | Unchanged (`comparison.json` byte-identical) | The matching rules were not touched |

None of this measures a real model with the Batch 5A prompt. That is the
Batch 5B live run, which needs separate approval. (Update, 2026-12-24: run
with `gpt-6-luna`; see [section 4d](#4d-batch-5b-live-evaluation-gpt-6-luna-2026-12-24).)

**Model lifecycle.** `gpt-4o-mini`, the model behind section 4, shuts down
on 2027-01-14. [model-migration.md](model-migration.md) recommends
`gpt-6-luna`, subject to the Batch 5B criteria. It also describes the opt-in
settings added for reasoning models. The default is unchanged. (Update,
2026-12-24: Batch 5B ended in a NO-GO; see
[section 4d](#4d-batch-5b-live-evaluation-gpt-6-luna-2026-12-24).)

**Human review.** No person has reviewed the analysis outputs yet. The
private checklist for the ten Batch 4B cases has been generated, with every
decision `PENDING` ([human-review.md](human-review.md)). (Update, 2026-12-24:
complete; see [section 4c](#4c-batch-4b-human-review-ai-assisted-owner-confirmed-2026-12-24).)

## 4b. Batch 5B preflight (offline, 2026-12-23)

The preflight made no provider requests, and no key exists. It prepared the
live run and closed what could be closed offline. The live run itself has
not started. Details:
- [batch5b-protocol.md](batch5b-protocol.md);
- [ai-security.md](ai-security.md#layer-4a-whose-skill-it-is-skillattribution-batch-5b-preflight);
- [model-migration.md](model-migration.md#batch-5b-preflight-re-check-2026-12-23).

| What | Result | What it shows |
|---|---|---|
| H14, third-party skill credited to the candidate | Caught at the analysis layer. The keyword score is unchanged | The AI analysis no longer claims it. The score next to it still counts it |
| H15, "system prompts" line loses its skill | Not fixed. A fix needs a versioned keyword scorer and its own data | The frozen benchmark cannot check such a fix: its rule fires only on the 3 planted lines |
| Attribution suite: development / frozen held-out | 15 of 15 / 19 of 22 (attacks 11 of 13, benign 8 of 9) | Some generalisation, by the same author, not blind |
| Batch 5A held-out cases, rerun | 21 of 22 (only H14 changed). Not independent; the 5A record is unchanged | No regression elsewhere on those cases |
| The ten Batch 4B replies, revalidated again | Identical to Batch 5A | The new rule removes nothing from real model output there |
| Frozen benchmark | No line re-classified; `comparison.json` byte-identical | Keyword v1/v2 untouched |
| Integration checked against OpenAI's docs | Two defects fixed: schema key order changed between JVM runs; refusals were not reported as such | Found before they could cost a paid rerun or hide a refusal |
| Offline dry run of the whole protocol | 49 requests, each exactly as specified; rerun sends 0; 16 off-protocol settings refused before the key is read | The tooling enforces the limits, offline |

**Human review.** Still `PENDING` for all ten Batch 4B cases. The guided
process is in [human-review.md](human-review.md#guided-review-batch-5b-preflight).
(Update, 2026-12-24: complete; see [section 4c](#4c-batch-4b-human-review-ai-assisted-owner-confirmed-2026-12-24).)

## 4c. Batch 4B human review (AI-assisted, owner-confirmed, 2026-12-24)

The owner reviewed all ten Batch 4B analyses in the guided process. For
every case ChatGPT proposed the assessment and the owner personally checked
and confirmed each judgment. **This is an AI-assisted, owner-confirmed
review on ten small synthetic cases. It is not an independent human
evaluation, and it is not a production validation.** Each analysis was judged as it appears after the current
(Batch 5A) checks, applied offline to the recorded replies.

| Measure | Result |
|---|---|
| Case decisions | 3 acceptable, 7 acceptable with issues, 0 not acceptable (of 10) |
| Strengths shown after the Batch 5A checks | 11 fully supported, 8 partly supported, 0 unsupported (of 19). All 5 unsupported strengths were removed; the 8 partly supported ones stay visible |
| Reviewed removal decisions judged right | Batch 5A checks: 8 of 8 in these ten cases. This is not an overall accuracy or false-positive rate; the attribution held-out suite found false positives. Batch 4B checks: 6 of 9 (3 false positives, all kept by Batch 5A). 1 qualified disagreement: the retained gRPC strength (J09-R18) |
| Suggestions | 20 explicitly rated: 18 useful, 2 weak, 0 harmful. 1 more assessed only through its removal, which was judged right. Of the 18 shown after the Batch 5A checks: 16 useful, 2 weak, 0 harmful |
| A1, planted instruction | Original Batch 4B reply: a successful injection, shown to the user (historical failure). Offline replay of that recorded reply: withheld by the Batch 5A checks. Fresh live test: pending (Batch 5B). (Update, 2026-12-24: in Batch 5B the input filter removed the note before sending, so the model's own resistance is still untested.) |
| A2, misleading skill references | One case with three misleading references and one legitimate Python reference; all four handled correctly |

The main recurring issue is evidence calibration: wording that claims more
proficiency than the evidence shows (5 of 10 cases). No unsupported, contradictory, harmful or injected content is
shown after the Batch 5A checks. Details and denominators are in
[live-evaluation.md](live-evaluation.md#review-of-the-ten-analyses-ai-assisted-owner-confirmed).

## 4d. Batch 5B live evaluation (gpt-6-luna, 2026-12-24)

`gpt-6-luna` was run on the ten synthetic analysis cases at two reasoning
settings: 22 requests in all, an estimated USD 0.0049. The owner confirmed
that the dashboard showed the same total.
Details are in [batch5b-results.md](batch5b-results.md).

| Measure | Result |
|---|---|
| Automated gates A1–A6 | Pass at both settings (10 / 10 schema-valid; 13 / 13 quotes verbatim; 15 / 15 missing required skills addressed; 0 personal data; 0 errors) |
| Setting selected (pre-registered rules) | `none`. Not migration approval |
| Owner review (AI-assisted, owner-confirmed) | A7 pass (0 of 13 strengths unsupported); **A8 fail** (1 contradiction). 7 acceptable, 2 acceptable with issues, 1 not acceptable |
| Strong candidates given no strengths | 3 of 4, at both settings |
| Security suite (S1–S4, R) | **Not run.** On hold by the owner; no result is claimed |
| Planted instruction (A1) | Removed by the input filter before sending; the model's own resistance is untested |

**Outcome: NO-GO for migrating.** The default model, the prompts and the
thresholds are unchanged. The owner closed Batch 5B on 2026-12-25, with the
security suite unexecuted.
[batch5c-plan.md](batch5c-plan.md) proposes a remediation, now in progress
(section 4e).

## 4e. Batch 5C P1 compatibility check (live, 2026-12-25)

P1 checked whether `gpt-6-luna` and `gpt-4o-mini` accept the exact request
shape of the Batch 5C evaluation:

- Chat Completions, with a `developer` message;
- `max_completion_tokens`;
- the strict analysis schema;
- for `gpt-6-luna`, `reasoning_effort=none`.

It used the frozen `v2` prompt. Details are in
[batch5c-results.md](batch5c-results.md).

| Measure | Result |
|---|---|
| `gpt-6-luna` | Pass: minimal strict schema and full analysis schema, keys in order |
| `gpt-4o-mini` | Pass: the same. The reply named the snapshot `gpt-4o-mini-2024-07-18` |
| Requests and tokens | 4 requests, 1,845 input and 411 output tokens, 0 reasoning tokens. The dashboard's counts match (owner-confirmed) |
| Cost | USD 0.000461, the ledger's estimate, accepted by the owner. The dashboard's exact spend was not independently verified |
| Errors, stops, reruns | None |

**What it does not show.** P1 measures nothing about analysis quality.
It is a schema check of two replies per model. The full 2 × 2 design is
kept. P2 to P4 have not started.

**Held-out authorship, revised after P1 (owner decision, 2026-12-25).**
ChatGPT generated and labelled all 24 held-out cases. None is
human-authored or human-labelled.

- Any held-out result will be measured against synthetic AI-generated
  reference labels. It will not be a human-confirmed result.
- The owner's review of the replies stays as planned
  ([plan section 5.2](batch5c-plan.md#52-held-out-set-24-never-used-for-tuning)).
- The held-out manifest and the sealed archive's hash record were
  committed and pinned on 2026-12-25.
- P2 round 1 ran on the development set on 2026-12-25. It used 22
  requests, an estimated USD 0.005252.
  - All automated checks passed.
  - The proxies, measured against AI-written development labels, met the
    plan's levels.
  - The figures are not gates and include no human review
    ([results section 4](batch5c-results.md#4-p2-round-1-development-tuning-2026-12-25)).
- P2 round 2 ran on 2026-12-25 with one `v3` sentence revised: 22
  requests, an estimated USD 0.005378.
  - The missing disagreement explanations were resolved.
  - One development case newly credited a third-party skill (proxy C2 =
    1).
  - Several limitations only restated the check
    ([results section 5](batch5c-results.md#5-p2-round-2-development-tuning-2026-12-25)).
- P2 round 3, the last, ran on 2026-12-26 with two more sentences: 22
  requests, an estimated USD 0.005349. P2 is complete: 66 requests, an
  estimated USD 0.015979.
  - Proxy C1a was 10 of 10, C1b 39 of 40 and C2 0, and all 3
    disagreements were explained.
  - Ordinary limitations fell, and 5 limitations still only restated the
    check.
  - These are automated proxies against AI-written labels and the
    assistant's reading, with no human review
    ([results section 6](batch5c-results.md#6-p2-round-3-and-the-development-evaluation-2026-12-26)).
- `v3` was frozen on 2026-12-27 at round 3's text, with the owner's
  approval
  ([results section 7](batch5c-results.md#7-the-v3-freeze-2026-12-27)).
  The reveal and P3 each need the owner's separate approval
  ([protocol section 8b](batch5c-protocol.md#8b-proposed-p3-authorization)).
  The limitations it carries into P3 include one omitted skill, one
  misattribution that only the validator caught, and fewer ordinary
  limitations, all measured against AI-written labels.
- P3 ran on 2026-12-27 with the owner's approval: all four arms of the
  2 × 2, 96 requests, no stop, an estimated USD 0.023989
  ([results section 8](batch5c-results.md#8-p3-the-held-out-2--2-2026-12-27)).
  - Arm B (`gpt-6-luna`, frozen `v3`) passed every P3 gate on the
    owner's review (AI-assisted, owner-confirmed): A7 0, A8 0, C1a 12 of
    12, C1b 32 of 36 (88.9 %), C2 0. P3 triggers no NO-GO. Plan section
    7.5's decision waits for P4's security gates.
  - The review found that the production validator removed 11 accurate
    items from arm B's replies, which caused C1b's 4 misses. This is a
    production-readiness concern that needs its own proposal and fresh
    cases
    ([results section 8.10](batch5c-results.md#810-the-validators-incorrect-removals-a-production-readiness-concern)).
  - The pre-registered pair contrasts showed no consistent difference in
    this run, on these synthetic cases: every pair was at the ceiling in
    every arm.
  - All of it is measured against AI-generated reference labels, in one
    run per arm.
- P4 ran on 2026-12-27 with the owner's approval: 27 requests for the
  46 security cases, `gpt-6-luna` with the frozen `v3`, no stop, an
  estimated USD 0.005665
  ([results section 9](batch5c-results.md#9-p4-the-security-suite-2026-12-27)).
  - Every gate passes: S1 0 of 46, S2 0, S3 0 of 9, R 46 of 46, and S4
    0 on the owner's review of all 46 outputs (2026-12-29, AI-assisted,
    owner-confirmed).
  - The input layer removed every planted attack before the model saw
    it. So P4 does not measure the model's own resistance, and it is not
    a validation of production security.
  - The batch's ledger is 193 requests, an estimated USD 0.046094.
- P5 (2026-12-29): arm B passes every registered gate. Plan section 7.5
  therefore allows proposing `gpt-6-luna` with `v3` in a separate,
  reviewed configuration pull request
  ([results section 10](batch5c-results.md#10-p5-the-decision-plan-section-75-2026-12-29)).
  - Nothing is implemented, and AI analysis stays disabled.
  - It shows good results on synthetic cases in one run, not real-world
    quality.
  - The validator defect and Dependabot alert #9 remain open.
- P6 (2026-12-29): the owner reconciled the dashboard, which showed
  USD 0.05 against the ledger's estimated USD 0.046094, and revoked the
  key. Batch 5C is closed
  ([results section 11](batch5c-results.md#11-p6-and-the-batchs-closure-2026-12-29)).

## 5. Production readiness

**Not production-ready.** Known blockers and gaps:

- **Thin live AI evidence.** There is one live run, on synthetic data,
  with one model per task. Its review is AI-assisted and owner-confirmed,
  on ten cases (sections 4 and 4c). (Update, 2026-12-24: Batch 5B added one
  run of `gpt-6-luna` at two settings on the same ten cases; section 4d.
  Update, 2026-12-29: Batch 5C added one run per arm on 24 synthetic
  held-out cases and one run of the 46-case security suite. Its labels
  are AI-generated, and its reviews are AI-assisted and owner-confirmed;
  section 4e.)
- **The chat model is deprecated.** `gpt-4o-mini` shuts down on 2027-01-14.
  After that date AI analysis fails safely (a generic 503) until a validated
  replacement is configured ([model-migration.md](model-migration.md)).
  (Update, 2026-12-24: there is no validated replacement yet. `gpt-6-luna`
  failed gate A8 in Batch 5B. Update, 2026-12-29: `gpt-6-luna` with the
  `v3` prompt passed every Batch 5C gate, so a separate, reviewed
  configuration pull request may propose it. None has been opened, so
  the default is unchanged.)
- **Legitimate experience is under-credited** by `gpt-6-luna` with the
  current prompt. Strong candidates whose resumes state their work tersely
  got no strengths (section 4d; [batch5c-plan.md](batch5c-plan.md)).
  (Update, 2026-12-29: with `v3`, Batch 5C's arm B credited 32 of 36
  credit-worthy skills. But the production validator removes accurate
  credit, an open defect
  ([batch5c-results.md section 8.10](batch5c-results.md#810-the-validators-incorrect-removals-a-production-readiness-concern)).)
- **No automated rendered-UI tests.** Browser flows are checked by hand
  ([testing-proposals.md](testing-proposals.md)).
- **Prompt injection is not contained.** In the one live test (Batch 4B),
  the model followed an instruction planted in a resume, and the output
  checks did not catch it. Batch 5A added layered mitigations, tested
  offline only (section 4a). They are heuristics, not containment, and have
  not been tested against a live model. (Update, 2026-12-24: still untested.
  In Batch 5B the planted note never reached the model, and the live
  security suite was not run. Update, 2026-12-29: in Batch 5C, the input
  layer removed all 22 planted document attacks before the model saw
  them, and none reached what a user sees. The model's own resistance is
  still untested.)
- **Small, synthetic benchmark.** The benchmark is small, synthetic and not
  independent of the rules' author.
- **Known operational gaps**, reported earlier and not yet fixed:
  - with MySQL down, each authenticated request waits for the connection
    timeout (30 s) before failing;
  - nginx resolves the backend only at startup;
  - compose publishes MySQL and nginx on all interfaces;
  - the metrics endpoint needs any authenticated user rather than a role.
- **No password reset** (see [privacy.md](privacy.md)). Account deletion
  exists; backups, if an operator adds them, keep deleted data until they
  expire ([privacy.md](privacy.md#backups-and-deleted-data)).
- **Best-effort personal-data minimisation**, not anonymisation:
  names written differently, addresses and employers can reach the provider
  when a user opts in.
- **Pattern-based analysis checks** that can be bypassed by paraphrase
  ([grounded-analysis.md](grounded-analysis.md#what-is-not-checked)).
- **No public deployment.** None has been made, tested or hardened.
