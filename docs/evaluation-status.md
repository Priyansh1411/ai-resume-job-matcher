# Evaluation status

What has been measured, how, and what has not, as of Batch 4B
(2026-12-23). Every number here comes from synthetic data; no real resume or
job posting was involved. Sections 1–3 involve no AI model. Section 4
reports the first live runs against a real provider (OpenAI), on synthetic
inputs only.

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
analysis outputs is pending.

## 5. Production readiness

**Not production-ready.** Known blockers and gaps:

- **Thin live AI evidence.** There is one live run, on synthetic data,
  with one model per task, and no human review yet (section 4).
- **Prompt injection is not contained.** In the one live test, the model
  followed an instruction planted in a resume, and the output checks did
  not catch it.
- **Small, synthetic benchmark.** The benchmark is small, synthetic and not
  independent of the rules' author.
- **Known operational gaps**, reported earlier and not yet fixed:
  - with MySQL down, each authenticated request waits for the connection
    timeout (30 s) before failing;
  - nginx resolves the backend only at startup;
  - compose publishes MySQL and nginx on all interfaces;
  - the metrics endpoint needs any authenticated user rather than a role.
- **No account deletion or password reset** (see [privacy.md](privacy.md)).
- **Best-effort personal-data minimisation**, not anonymisation:
  names written differently, addresses and employers can reach the provider
  when a user opts in.
- **Pattern-based analysis checks** that can be bypassed by paraphrase
  ([grounded-analysis.md](grounded-analysis.md#what-is-not-checked)).
- **No public deployment.** None has been made, tested or hardened.
