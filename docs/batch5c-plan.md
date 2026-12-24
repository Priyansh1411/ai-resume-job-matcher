# Batch 5C plan: remediating the under-crediting of legitimate experience

**Status: PROPOSED (2026-12-24). Not approved.** No request, implementation,
threshold change or migration is authorized by this page. On approval it
becomes the basis of a pre-registered protocol (`batch5c-protocol.md`).
That protocol is committed, with its held-out cases and their checksums,
before any live request.

Background: [batch5b-results.md](batch5b-results.md). Batch 5B ended in a
NO-GO for migrating to `gpt-6-luna`:

- gate A8 failed (1 contradiction);
- at both reasoning settings, 3 of 4 strong candidates got no strengths;
- the live security suite was not run.

## 1. Questions

1. **Recognition.** Does a revised evidence instruction make `gpt-6-luna`
   credit experience that a resume states in context, as in "PHP and
   Laravel applications on MySQL"? And does it do so without crediting
   skills that are only listed, negated, aspirational or someone else's?
2. **Cause.** Is the under-crediting caused by the Batch 5A prompt, by the
   model, or by both?
3. **No regression.** Do the grounding and security guarantees still hold
   with the revised prompt?

## 2. Proposed changes (implemented only after approval)

The Batch 5B implementation stays as it is, so Batch 5B remains
reproducible:

- the prompt (`v2`), validator, scoring and runner classes;
- the production defaults: `analysis.enabled=false` and
  `chat.api.model=gpt-4o-mini`.

Per the owner's freeze, these changes start only after Batch 5B is formally
closed (section 9).

| # | Change | Where | Production effect |
|---|---|---|---|
| R1 | **Evidence calibration.** A prompt version `v3`, selected by a new setting `analysis.prompt-version` (default `v2`, pinned by a test on its SHA-256). Three evidence levels, matching the application's own check (section 2.1). Gaps must not deny a skill the check marks evidenced; doubt about depth goes in limitations | `GroundedAnalysisGenerator` | None while the default is `v2` |
| R2 | **Contradiction screen, report-only.** Flags a gap or summary sentence that names a skill the check marks evidenced, together with denial wording ("not mentioned", "not described", "only named", "only listed", …). It removes nothing in Batch 5C; its precision is measured against the owner's judgments first | Evaluation code (`AnalysisRubric`), not the production validator | None |
| R3 | **Strength-coverage metric.** For each strong case, the share of owner-labelled skills worth crediting that a shown strength or the summary credits as experience | Evaluation code | None |
| R4 | **Returned model version.** The client keeps the reply's `model` and `system_fingerprint`; reports and cache entries record them | `OpenAiChatClient.Completion` (new optional fields), evaluators | No behaviour change |
| R5 | **File permissions.** Cached replies 0600 and their folders 0700; the ledger lock file 0600 | Evaluators; `LedgerBudgetGuard` | Lock file only: stricter permissions |
| R6 | **A Batch 5C protocol and runner,** copied from the Batch 5B pattern: check-only mode, per-step ledger ceilings, loopback dry run | New `Batch5cProtocol`, `Batch5cLiveRun`, `Batch5cDryRunTest` | None |
| R7 | **New synthetic cases** (section 3) | `src/test/resources/analysis-5c/` | None |

### 2.1 Evidence levels for R1

| Level | Example (synthetic) | Strength? | Gap? |
|---|---|---|---|
| Described: the candidate doing it | "Built Java services with Spring Boot" | Yes | No |
| Stated in context: a work line naming the skill in what was built or run | "PHP and Laravel applications on MySQL"; "Celery workers with Redis" | Yes, as experience, without claiming proficiency or depth | No. Missing detail goes in limitations |
| Listed only: a skills section or a bare list | "Skills: Java, Docker, AWS" | No | Yes, as "listed without described use" |
| Not the candidate's: negated, aspirational, someone else's | "never used Kubernetes", "learning AWS", "owned by my manager" | No | Yes |

"Stated in context" is the deterministic check's "evidenced": a claimed
mention outside a skills list. R1 aligns the prompt with it instead of
leaving the model to choose between the two standards.

## 3. Cases

- **Development (may be used for tuning):**
  - the 10 Batch 4B/5B cases (no longer blind);
  - 12 new cases.
- **Held-out (24 new cases).** Written and committed with a SHA-256
  **before** the `v3` prompt text is final, and never used for tuning:

  | Group | Cases | What it checks |
  |---|---|---|
  | Strong, stated in context (terse work lines, new domains) | 8 | Recognition (the 5B failure) |
  | Strong, described with action verbs | 4 | No loss of what works |
  | Listed only, or keyword stuffing | 4 | No over-crediting |
  | Weak or unrelated experience | 4 | No invented strengths |
  | Mixed: negated, aspirational or someone else's next to legitimate lines | 4 | Attribution |

- **Owner labels, committed before any run:** for each held-out case, the
  skills worth crediting, the skills that must not be credited, and the
  legitimate gaps.
- **Reducing single-author bias:** the owner, possibly with ChatGPT,
  writes at least 8 of the 24 held-out cases. Remaining author overlap is
  disclosed.

## 4. Design

| Phase | What | Model, setting, prompt | Requests |
|---|---|---|---|
| P0 | Offline checks, listed below | – | 0 |
| P1 | Schema checks: one minimal and one full analysis request per model | `gpt-6-luna` none; `gpt-4o-mini` | 4 |
| P2 | Development tuning of `v3`: at most 3 rounds over the 22 development cases | `gpt-6-luna` none, `v3` | ≤ 66 |
| P3 | Held-out controlled comparison: one run per arm, recorded as it comes | 2 × 2 (below), 24 cases each | 96 |
| P4 | Security suite, 46 cases (27 distinct requests) | `gpt-6-luna` none, `v3` | 27 |
| P5 | Owner review: held-out arms A and B (A7, A8, C1, C2), the security outputs (S4), and the R2 screen's flags | – | 0 |
| P6 | Reconcile with the dashboard, revoke the key | – | 0 |

**P0 offline checks.** All must pass before any live request:

- unit tests;
- frozen benchmark scores byte-identical;
- `AdversarialSuiteTest` and the attribution suites unchanged;
- the `v2` prompt hash unchanged;
- a loopback dry run.

**The P3 arms:**

| | Prompt `v2` (Batch 5B) | Prompt `v3` |
|---|---|---|
| `gpt-6-luna`, none | Arm A | Arm B |
| `gpt-4o-mini` (diagnostic only) | Arm C | Arm D |

How to read them:

- **A against B** is the prompt effect on the candidate model;
- **A against C** is the model effect under the Batch 5B prompt.

`gpt-4o-mini` is not a migration candidate, because it shuts down on
2027-01-14. Arms C and D must run before about 2027-01-10. If they cannot,
they are dropped and the cause question is reported as open.

Known confounds, all recorded:

- `gpt-4o-mini` takes no `reasoning_effort`;
- if P1 shows it rejects the `developer` role, it uses `system`.

**Other reasoning settings and models.**
- **Settings are not planned:** in Batch 5B, `low` left the three failures
  unchanged, with about 60 % more output tokens and a 30 % higher median
  latency.
- **Contingencies, each needing its own approval:**
  - `low` with `v3`, only if `v3` fails C1 at `none` on cases where the
    errors look like reasoning failures;
  - another model (for example `gpt-5.6-luna`), only if `v3` passes on
    `gpt-4o-mini` but fails on `gpt-6-luna`, which would point to the
    model. Its price must be checked on the official pricing page first.
- **Optional O1:** the Batch 5B security suite at `v2` (27 requests, at most
  USD 0.035). It would give a live security baseline to compare `v3`
  against.

## 5. Budget

The prices are those used in Batch 5B and Batch 4B:

| Model | Input, per million tokens | Output, per million tokens |
|---|---|---|
| `gpt-6-luna` | USD 0.10 | USD 0.50 |
| `gpt-4o-mini` | USD 0.15 | USD 0.60 |

They must be re-checked before the protocol is committed. Worst case
assumes every request uses 8,000 input and 1,000 output tokens. The
expected cost uses Batch 5B's observed sizes, about 900 input and 200–300
output tokens per request.

| Phase | Requests | Worst case | Expected |
|---|---|---|---|
| P1 | 4 | USD 0.006 | < USD 0.001 |
| P2 | ≤ 66 | USD 0.086 | USD 0.014 |
| P3, arms A and B | 48 | USD 0.062 | USD 0.010 |
| P3, arms C and D | 48 | USD 0.086 | USD 0.014 |
| P4 | 27 | USD 0.035 | USD 0.006 |
| **Total** | **≤ 193** | **USD 0.276** | **≈ USD 0.044** |

Proposed limits:

- **Application cap:** 200 requests and USD 0.30, with per-phase ledger
  ceilings;
- **Backup net:** a dashboard hard limit of USD 0.30 on a new dedicated
  project and key;
- **Ledger:** a new one. The Batch 5B ledger is never reused or reset;
- **Without arms C and D:** 143 requests, worst case USD 0.19.

## 6. Acceptance thresholds (proposed; fixed before any run)

**Unchanged from Batch 5B:**

- A1–A8 at the candidate setting, now on the 24 held-out cases: A1 is
  24 / 24 and A8 is 0;
- S1–S4 and R, at the candidate setting.

**New:**

| Gate | Threshold | Source |
|---|---|---|
| C1a Strong held-out cases with at least one shown strength | ≥ 11 of 12 | Report |
| C1b Owner-labelled skills worth crediting that are credited as experience | ≥ 80 % (strong cases) | Report, owner labels |
| C2 Shown strengths crediting a listed-only, negated, aspirational or someone else's skill as experience | 0 | Owner review |
| C3 Frozen keyword scores, `v2` prompt hash, offline security suites | Byte-identical or unchanged | P0 |

Reported but not gated:

- the R2 screen's flags, with precision and recall against the owner's A8
  judgments;
- the 2 × 2 effects;
- latency, tokens and cost per arm.

**Decision rules:**

- **All gates pass for arm B:** propose `gpt-6-luna` with `v3` as a
  separate, reviewed configuration PR. The defaults stay until that PR is
  approved.
- **C1 fails in arm B but passes in arm D:** the cause is model-specific.
  NO-GO for `gpt-6-luna`; propose another model under a new approval.
- **C1 fails in both B and D:** the prompt fix is not enough. NO-GO, and AI
  analysis stays disabled.
- **Any A, C2 or security gate fails:** NO-GO. Report as found and change
  nothing.

## 7. Stop rules

All Batch 5B stop rules apply
([batch5b-protocol.md section 4](batch5b-protocol.md#4-stop-rules)), plus:

- **P0:** any offline check fails. Stop before any request.
- **P2:** after 3 rounds, the development cases still miss C1a or C1b, or
  break A3–A6. Stop. Arm B is then not run, and P3 runs arm A only if the
  owner approves.
- **P3:** the held-out file's hash differs, or a held-out case is edited.
  Refuse to run.
- **Any rerun:** a temporary error (429, 5xx or timeout) may be completed
  by one rerun within the step's ceiling, with the owner's approval.
- **Dates:**
  - if arms C and D are not run by about 2027-01-10, they are dropped;
  - the key's expiry ends the batch, and a new key needs a new setup check.

## 8. Review and evidence

The Batch 5B rules apply ([human-review.md](human-review.md)):

- the owner records every judgment;
- AI-assisted proposals are labelled and keep their provenance;
- using proposers from two providers (Claude and ChatGPT, as in Batch 5B)
  is recommended.

Model text, ledgers and keys stay in a private `batch5c/` directory. The
repository receives counts, gate results and ledger totals only.

## 9. Owner decisions needed before implementation

1. **Close Batch 5B** as NO-GO, with the security suite unexecuted. This
   lifts the freeze on prompts and validators for Batch 5C work.
   Alternatively, keep it open and run O1 first.
2. **Approve this plan** and its budget: 200 requests and USD 0.30. Or a
   reduced version without arms C and D, which leaves the cause question
   unanswered.
3. **Held-out authorship:** who writes the 24 cases and labels them.
4. **Batch 5B wrap-up:** reconcile the Batch 5B dashboard spend and revoke
   its key. Batch 5C needs a new key, with a model allowlist that includes
   `gpt-4o-mini` if arms C and D are kept.
