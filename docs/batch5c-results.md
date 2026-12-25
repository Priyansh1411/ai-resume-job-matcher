# Batch 5C results

**Status: in progress.** P1 is complete and was closed by the owner on
2026-12-25. P2 to P4 have not started, and each needs its own approval.

This page holds counts, gate results and ledger totals only. Model output,
the ledger itself and the key stay in the owner's private evaluation
directory. The pre-registered plan is
[batch5c-plan.md](batch5c-plan.md), and the steps are in
[batch5c-protocol.md](batch5c-protocol.md).

## 1. P1: request-shape compatibility (2026-12-25)

**What P1 checks.** Whether each model accepts the exact request shape the
later phases send, using the frozen `v2` prompt (SHA-256 `e816c699…9d10`):

- Chat Completions, with a `developer` message;
- `max_completion_tokens`;
- the strict analysis `json_schema`;
- for `gpt-6-luna`, `reasoning_effort=none`.

Each model got one minimal strict-schema request (64 output tokens) and
then one full analysis request on a synthetic pair that belongs to no
evaluation. No `v3` text and no held-out material was sent. No prompt,
threshold, setting or production default was changed.

**Authorization.** The owner authorized P1 on 2026-12-25 with these
limits: 4 requests, USD 0.0062, 32,000 input tokens, 2,128 output tokens,
and no reruns. The run used the runner on `main` at `9b95e2d`, from
08:28 to 08:29 UTC.

| Step | Model | Minimal strict schema | Full analysis schema | Requests | Input / output tokens | Reasoning tokens | Result |
|---|---|---|---|---|---|---|---|
| `p1-schema-luna` | `gpt-6-luna` | Pass | Pass, keys in schema order | 2 | 920 / 178 | 0 | **Pass** |
| `p1-schema-mini` | `gpt-4o-mini` | Pass | Pass, keys in schema order | 2 | 925 / 233 | 0 | **Pass** |
| **Total** | | | | **4** | **1,845 / 411** | **0** | |

**What came back.**

- **`gpt-6-luna`** named itself `gpt-6-luna` and returned no system
  fingerprint.
- **`gpt-4o-mini`** named its snapshot, `gpt-4o-mini-2024-07-18`, and
  returned a different system fingerprint for each of its two requests.
  The provider's backend can therefore change between calls, which
  matters when comparing arms run minutes apart.

**What it shows.** Both models accepted the request shape in full,
including the `developer` role and `max_completion_tokens`. OpenAI's pages
had not said whether `gpt-4o-mini` accepts those two. The pre-registered
rule to drop arms C and D therefore does not apply.

**What it does not show.** P1 measures nothing about analysis quality.
These are two replies per model, checked only against the schema.

**Errors and deviations.** None. There were no errors, temporary errors,
stops or reruns, and no model outside the plan.

## 2. Ledger and reconciliation

| | Requests | Input tokens | Output tokens | Total tokens | Cost (USD) |
|---|---|---|---|---|---|
| Ledger (application estimate) | 4, all settled | 1,845 | 411 | 2,256 | 0.000461 (`gpt-6-luna` 0.000182, `gpt-4o-mini` 0.000279) |
| OpenAI dashboard (owner-confirmed, 2026-12-25) | 4 | 1,845 | 411 | 2,256 | Not independently verified |
| Caps | 4 | 32,000 | 2,128 | | 0.0062 |

- **Counts:** the request and token totals match exactly.
- **Cost:** the owner accepted the ledger's estimate of USD 0.000461. It
  is below the plan's expected USD 0.001–0.0016 because the analysis
  replies were short.
- **Not independently verified:** the dashboard's exact spend and its
  per-model breakdown.
- **The ledger** keeps all 4 attempts. It is never reset.
- **Budget used:** 4 of the batch's 200 requests, and USD 0.000461 of
  USD 0.30.

**Unchanged by P1:**

- the key, the project's USD 0.30 monthly hard limit and the key's own
  USD 0.30 limit;
- the January adjustment
  ([protocol section 3.3](batch5c-protocol.md#33-set-the-hard-spend-limit)):
  before the first January request, the limit is lowered to USD 0.30
  minus December's spend. If December's spend stays at P1's, that is
  USD 0.29.

## 3. Design after P1

**The owner kept the full 2 × 2 design, arms A to D** (`design=full`),
because both models passed. Arms C and D still depend on two dates:

- `v3` frozen by 2027-01-09, checked at the P3 freeze checkpoint;
- arms C and D run by 2027-01-10.

**Before P2:**

1. **Done (2026-12-25).** The owner validated and sealed the held-out
   cases and sent the two hash texts
   ([batch5c-case-authoring.md](batch5c-case-authoring.md)). Under the
   owner's revised decision (2026-12-25, after P1), ChatGPT generated and
   labelled all 24 cases.
   - None is human-authored or human-labelled.
   - The labels are synthetic AI-generated reference labels, not
     human-confirmed ground truth
     ([plan section 5.2](batch5c-plan.md#52-held-out-set-24-never-used-for-tuning)).
2. **Done (2026-12-25).** The assistant committed and pinned those texts
   only. The P2 check-only now accepts the commitment.
3. **Pending.** The owner approves P2 with its caps: at most 3 rounds of
   22 requests, and at most 70 attempts in the ledger by the end of P2
   ([protocol section 8a](batch5c-protocol.md#8a-proposed-p2-authorization)).
