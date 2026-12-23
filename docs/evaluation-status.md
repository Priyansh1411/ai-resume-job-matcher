# Evaluation status

What has been measured, how, and what has not, as of Batch 4
(2026-12-23). Every number here comes from synthetic data. No real resume,
no real job posting and no real AI model was involved.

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
| Backend `./mvnw verify` | 483 tests, 0 failures, 0 errors, 0 skipped | Includes MySQL integration tests. The two live evaluations are excluded by name and are not counted |
| Frontend `npm test` | 37 of 37 pass | Plus `oxlint`, `tsc -b` and `vite build`, all passing |
| Docker E2E (`e2e/run.sh`) | See the Batch 4 report | Black-box, against a local mock provider |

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

## 4. Semantic, hybrid and generative quality

| What | Status |
|---|---|
| Semantic similarity (embeddings), modes C and D | **NOT EVALUATED.** The harness `LiveEmbeddingEvaluation` is ready but disabled |
| Hybrid keyword + semantic score | **NOT EVALUATED**; not in production |
| Grounded AI analysis with a real model | **NOT EXECUTED.** The harness `LiveAnalysisEvaluation` and its rubric are ready but disabled |

**Why not.** No dedicated, restricted API key or confirmed provider-side
spending safeguards have been supplied, and the live runs need both. The
steps that unblock them are in
[ai-safeguards.md](ai-safeguards.md#unblocking-a-live-run-secure-local-steps).

## 5. Production readiness

**Not production-ready.** Known blockers and gaps:

- **No live AI quality evidence.** The AI features have only been tested
  against mocks (section 4).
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
