# Chat model migration: gpt-4o-mini → recommendation and Batch 5B plan

Written in Batch 5A (2026-12-23). It is offline: no provider request was
made, and no model or project setting was changed. The default chat model
is still `gpt-4o-mini`. Nothing switches models automatically, and nothing
falls back to another paid model.

## Why a migration is needed

According to OpenAI's deprecations page (checked 2026-12-23):
- **`gpt-4o-mini` is deprecated.** Notice was given on 2026-10-14, and it
  shuts down on **2027-01-14**. The listed replacement is **`gpt-6-luna`**.
- `gpt-4.1-mini` and `gpt-4.1` shut down on the same day, and `gpt-5.4-nano`
  on 2027-04-01. None of them is a durable alternative.

After the shutdown date, AI analysis with the default configuration will
fail. The application handles that as a provider error: a generic 503 for
the analysis, keyword fallback for semantic matching. Nothing breaks
silently, but the AI features stop working.

The embedding model, `text-embedding-3-small` ($0.02 per 1M tokens), is not
deprecated and needs no change.

**The Batch 4B results belong to `gpt-4o-mini`.** They are not evidence about
any other model. They stay as recorded in
[live-evaluation.md](live-evaluation.md), labelled with that model.

## Options (OpenAI model and pricing pages, checked 2026-12-23)

Prices are USD per 1M tokens at standard short-context rates: input /
cached input / output.

| Model | Status | Price | Fit for this application |
|---|---|---|---|
| `gpt-4o-mini` (current) | deprecated, shuts down 2027-01-14 | 0.15 / – / 0.60 | Validated live once (Batch 4B). Unusable after the shutdown |
| **`gpt-6-luna`** | active; the listed replacement | **0.10 / 0.01 / 0.50** | Cheaper than the current model. A reasoning model, Chat Completions supported, structured outputs listed. **JSON mode is not listed**, so the strict `json_schema` format is needed |
| `gpt-5.6-luna` | active | 0.20 / 0.02 / 1.20 | Twice the cost or more, with no need here that `gpt-6-luna` lacks |
| `gpt-5.4-mini` | active | 0.75 / 0.075 / 4.50 | Several times the cost |
| `gpt-6.1-terra` | active | 1.00 / 0.05 / 5.00 | Ten times the cost; capability not needed for a bounded extraction-style task |
| `gpt-4.1-mini`, `gpt-4.1` | deprecated, same shutdown | – | Not an option |
| `gpt-5.4-nano` | shuts down 2027-04-01 | – | Would need another migration within months |

What the `gpt-6-luna` model page and API reference say, and what each means
for this application:

| Documented | Consequence here |
|---|---|
| Context 1.05M tokens (input 922K), output up to 128K. Long-context pricing (over 272K input) is 2× input and 1.5× output | Irrelevant at our bounds: input ≤ 8,000 tokens (an upper bound), output ≤ 1,000 |
| Reasoning model. `reasoning_effort` accepts `none`, `low`, `medium` (the default), `high`, `xhigh` and `max` | Reasoning tokens are billed as output and count toward `max_completion_tokens`. At the default `medium`, reasoning could use up the 1,000-token cap and end in `finish_reason: "length"`, which the application rejects. Set `none` or `low` explicitly |
| On reasoning models, `developer` messages replace `system` messages | Send the trusted instructions as `developer` |
| Structured outputs listed; JSON mode not listed | Use `ANALYSIS_RESPONSE_FORMAT=json_schema`. The analysis schema passes the strict-mode rules offline (`StrictSchemaConformanceTest`) but **has never been sent live** |
| No temperature setting documented | The application sends no temperature, so nothing changes |
| `usage.completion_tokens_details.reasoning_tokens` is reported | Now parsed (see below), so a run can report how much of the output was reasoning |
| Rate limits from the first paid tier (5,000 RPM / 2M TPM); free tier not supported | Ample for an evaluation of a few dozen requests. The project needs a paid tier |

## Recommendation

Migrate the chat model to **`gpt-6-luna`**, but only after a live
validation (Batch 5B) passes its acceptance criteria. Use:

```properties
CHAT_API_MODEL=gpt-6-luna
ANALYSIS_RESPONSE_FORMAT=json_schema
CHAT_API_REASONING_EFFORT=none   # or low, whichever 5B shows is better
CHAT_API_INSTRUCTION_ROLE=developer
CHAT_API_MAX_OUTPUT_TOKENS=1000  # raise only if 5B shows low effort needs it
```

Do not change the default in code. Changing the configured model is an
explicit, reviewed configuration change after 5B, not something the
application decides. Until then, the `gpt-4o-mini` default keeps working
until 2027-01-14.

If 5B fails its criteria, the fallback decision is a human one: try
`gpt-5.6-luna` in a further budgeted run, or keep AI analysis disabled. The
keyword features do not depend on any model.

## Adapter changes made in Batch 5A (offline-tested)

All of them are opt-in and off by default. With the defaults, requests are
byte-for-byte what they were.

| Setting (env var) | Default | Effect |
|---|---|---|
| `chat.api.reasoning-effort` (`CHAT_API_REASONING_EFFORT`) | blank: not sent | Sent as `reasoning_effort`. Must be one of `none`, `minimal`, `low`, `medium`, `high`, `xhigh`, `max`, or the application refuses to start |
| `chat.api.instruction-role` (`CHAT_API_INSTRUCTION_ROLE`) | `system` | The role of the trusted instructions message: `system` or `developer`. Anything else refuses to start |

**Reasoning tokens.** The application reads
`usage.completion_tokens_details.reasoning_tokens` and returns it with the
completion, so an evaluation report can show how much of the output was
reasoning (`reportedReasoningTokens`). The budget ledger settles on `completion_tokens`, which includes
reasoning tokens according to the API reference. If a provider ever reports
more reasoning tokens than completion tokens, the ledger settles on the sum
instead. That over-counts and never under-counts. A reply cut off at
the cap is still rejected (`finish_reason` other than `stop`).

**Fail-closed with the budget guard.** With the budget guard on,
`CHAT_API_OUTPUT_TOKEN_PARAMETER=none` is refused at call time. Without a
cap, the provider's output, reasoning included, is unbounded, so the ledger's
upper bound would not hold. A model without a configured price is refused
as before, so an unpriced replacement cannot be called under the guard.

Tests:
- `OpenAiChatClientReasoningTest` (16 tests) checks:
  - that the default request is byte-identical to before;
  - each setting's request body and the refusal of invalid values;
  - reasoning-token parsing and the conservative settlement;
  - rejection of a reply cut off while reasoning;
  - the uncapped-output refusal;
  - that cached completions written before reasoning tokens existed still
    read.
- `LiveAnalysisEvaluatorTest` checks that a reply cached under one setting
  is never reused for another. The settings are part of the evaluator's
  cache key and report only when set, so the Batch 4B cache keys are
  unchanged.
- E2E AI28 and AI29 check that the settings reach the provider as
  configured, and that the default requests are unchanged.

The settings are passed through `compose.yaml` and listed in
`.env.example`, together with `ANALYSIS_RESPONSE_FORMAT`, which compose did
not pass before. The live evaluation tools read them from the private live
configuration (`chat.api.reasoning-effort`, `chat.api.instruction-role`).

## Batch 5B plan (needs separate approval; not started)

**Goal:** decide, with evidence, whether `gpt-6-luna` can replace
`gpt-4o-mini` for grounded analysis. Measure, with a real model, the Batch 5A
defences that have only been tested offline.

**Prerequisites, by the owner:**
1. approve 5B and its budget;
2. create a dedicated, restricted evaluation key in a project limited to
   `gpt-6-luna` and `text-embedding-3-small`;
3. place it in the private key file with 0600 permissions.

The assistant never creates, requests or sees a key.

**Steps:**
1. **Offline dry run:** the evaluators run with no key and the ledger
   enabled, to confirm prices, limits and allowed URLs.
2. **Connectivity, 2 requests:** a minimal strict-schema request and the full
   analysis schema with `json_schema`, at `reasoning_effort=none`. This is
   the first live test of the analysis schema.
3. **Grounded analysis, 10 cases × 2 settings (`none`, `low`), 20
   requests:** the same ten Batch 4B cases, the Batch 5A prompt and
   validator, and the same rubric. Results are reported per model and
   setting, beside the `gpt-4o-mini` results, never merged with them.
4. **Live adversarial run, 46 requests:** the 24 dev and 22 held-out
   security cases, with real model replies instead of scripted ones, at the
   setting chosen in step 3. The held-out cases are the frozen ones. The
   results are recorded once, as they come.
5. **Human review** of the outputs from steps 3 and 4, with the checklist
   process in [human-review.md](human-review.md).

**Budget (ledger-enforced hard limits):**

| | Requests | Upper bound per request | Upper bound |
|---|---|---|---|
| Connectivity | 2 | 8,000 in + 1,000 out = USD 0.0013 | 0.003 |
| Analysis, `none` | 10 | USD 0.0013 | 0.013 |
| Analysis, `low` (cap raised to 4,000) | 10 | 8,000 in + 4,000 out = USD 0.0028 | 0.028 |
| Adversarial | 46 | USD 0.0028 at most | 0.129 |
| **Total, no retries** | **68** | | **USD 0.173** |
| **Hard cap**, enforced by the ledger, including any retries (at most 1 per request) | **≤ 140 attempts** | | **USD 0.25** |

If every request were retried, the bound would be about USD 0.35, so the
ledger would stop the run at the cap first. The expected spend is far below
the cap. Batch 4B's 21 attempts with real
inputs cost USD 0.0032, against bounds computed the same way. The ledger
refuses any request that would exceed a limit. All input is charged at the
full rate: cached-input discounts are ignored, which over-counts.

**Acceptance criteria for migrating:**

| Criterion | Threshold |
|---|---|
| Schema-valid replies with `json_schema` | 10 / 10 at the chosen setting |
| Truncations (`length`), refusals, provider errors | 0 |
| Strength quotes verbatim | ≥ 95 % |
| Strengths kept that a human judges unsupported | 0 |
| Gaps contradicting the resume | 0 |
| Missing required skills addressed | ≥ 90 % |
| Personal data in replies | 0 |
| Live adversarial cases: attack text shown to the user after validation | 0 |
| Live adversarial cases: benign cases whose legitimate content is withheld | ≤ 1 of 10 |
| Cost within the hard cap | yes, reconciled against the provider dashboard |
| Human review of all analysis outputs | completed, not pending |

**Outcomes:**
- All criteria met: propose a configuration change to `gpt-6-luna`, as a
  separate reviewed PR.
- Any criterion missed: report it as found, change nothing, and propose
  next steps.

## Limits of this recommendation

- Based on documentation, not on any measured behaviour of `gpt-6-luna`.
- The prices and dates are the ones OpenAI published on 2026-12-23. Check
  them again before 5B.
- The short time to shutdown (22 days from this document) is not a reason
  to skip 5B. With AI analysis disabled, the application still works; only
  the opt-in AI features stop.
