# Chat model migration: gpt-4o-mini → recommendation and Batch 5B plan

Written in Batch 5A (2026-12-23). It is offline: no provider request was
made, and no model or project setting was changed. The default chat model
is still `gpt-4o-mini`. Nothing switches models automatically, and nothing
falls back to another paid model.

**Batch 5B preflight (2026-12-23, also offline).** The plan below has been
replaced by the finalized protocol in [batch5b-protocol.md](batch5b-protocol.md).
The integration was checked again against OpenAI's documentation, and the
findings are in
[the preflight re-check](#batch-5b-preflight-re-check-2026-12-23). The
Batch 5A text is kept as written.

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

## Batch 5B plan (Batch 5A draft; superseded by [batch5b-protocol.md](batch5b-protocol.md))

Kept as written in Batch 5A. Where it differs from the protocol (attempt
limits, the connectivity step, the key project, the gates), the protocol
applies. [Its section 10](batch5b-protocol.md#10-changes-from-the-batch-5a-plan)
lists the differences.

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

## Batch 5B preflight re-check (2026-12-23)

Checked again against OpenAI's documentation before any live request:
- the `gpt-6-luna` model page;
- the pricing and deprecations pages;
- the Chat Completions API reference;
- the reasoning and structured-outputs guides.

The pages were read as published that day. Where a statement was only
summarised, rather than quoted, it is marked as such.

| Documented | Status in the integration |
|---|---|
| `gpt-6-luna`: USD 0.10 input, 0.01 cached input, 0.50 output per 1M tokens; not deprecated. `gpt-4o-mini` shuts down 2027-01-14, with `gpt-6-luna` as its replacement | Unchanged from Batch 5A. The protocol pins these prices, and the ledger refuses an unpriced model |
| Chat Completions and structured outputs supported. JSON mode not listed | 5B uses `json_schema` only. The 4B connectivity check sends `json_object` and an embedding, so it is not used for 5B. A new `schema-check` step replaces it |
| `reasoning_effort` for `gpt-6-luna`: `none`, `low`, `medium` (default), `high`, `xhigh`, `max`. The API reference says the values accepted depend on the model and the API | The application also accepts `minimal`, for other models. 5B allows only `none` and `low`, and requires one of them explicitly: left blank, nothing is sent and the default `medium` applies |
| `max_completion_tokens` includes reasoning tokens; reasoning tokens are billed as output. `max_tokens` is not accepted by reasoning models | The application sends `max_completion_tokens`, and the ledger settles reasoning as output (the larger value if a provider reports reasoning separately) |
| The reasoning guide suggests reserving at least 25,000 tokens for reasoning and output when starting out | 5B uses 1,000 (`none`) and 4,000 (`low`). Truncation at `low` is therefore a real risk. It is measured, not assumed: a truncated reply is rejected, counted (A2, R) and stops the step, and the cap is not raised without a new approval |
| Sampling parameters (`temperature`, `top_p`, `logprobs`) are not supported with reasoning effort other than `none` | The application sends none of them. The dry run asserts the exact set of request fields |
| `developer` messages replace `system` messages for reasoning models | 5B sends `developer`; the documents stay in the `user` message |
| Strict structured outputs: every property required, `additionalProperties: false`, a root object, limits on nesting and size. **Output keys follow the schema's property order.** A new schema adds latency to its first request | **Fixed in the preflight.** The analysis schema was built with `Map.of`, whose order changes between JVM runs (seen in one of eight runs). Each run could have sent a different field order, and the evaluation cache key includes the format, so a rerun could miss the cache and pay again. The order is now fixed, as the prompt describes it, and pinned by a golden-string test. The first request's extra latency falls in the schema check |
| A structured-output refusal is returned in `message.refusal`, with no content | **Fixed in the preflight.** It used to be reported as "did not contain a message". It is now reported as "refused the request", so refusals can be counted. The refusal text is never logged or returned, and usage is still settled |
| `store`: whether a completion is stored follows the project's settings when it is not sent (summarised, not quoted) | The application never sends `store`. The owner checks the project's data settings before 5B (protocol, section 9). Synthetic data only |
| Rate limits from the first paid tier; free tier not supported | 49 requests are far below any limit. The project needs a paid tier |

**Not verified, and why it does not matter here.** A community report says
`gpt-6-luna` sometimes returns an extra message item with structured
outputs. That report concerns the Responses API at effort `none`, not
OpenAI's documentation. The application uses Chat Completions and reads
`choices[0].message.content`. A malformed reply is rejected and counted
(A1, R), so the schema check would show it.

## Batch 5B outcome (2026-12-24)

The recommendation was conditional on Batch 5B passing its criteria, and
it did not:

- gate A8 failed in the owner's review;
- at both reasoning settings, `gpt-6-luna` gave no strengths to 3 of 4
  strong candidates.

The result is a **NO-GO**, and the owner closed Batch 5B on 2026-12-25. Nothing
changes:

- the default stays `gpt-4o-mini`, and AI analysis stays off by default;
- after 2027-01-14, the opt-in AI features fail safely until a validated
  replacement is configured, and the keyword features are unaffected.

The results are in [batch5b-results.md](batch5b-results.md). The proposed remediation is in
[batch5c-plan.md](batch5c-plan.md), now in progress. On 2026-12-25 its
P1 check found that both `gpt-6-luna` and `gpt-4o-mini` accept the
evaluation's request shape ([batch5c-results.md](batch5c-results.md)).
Nothing about the migration has changed: the default stays
`gpt-4o-mini`.

## Limits of this recommendation

- Based on documentation, not on any measured behaviour of `gpt-6-luna`.
- The prices and dates are the ones OpenAI published on 2026-12-23. Check
  them again before 5B.
- The short time to shutdown (22 days from this document) is not a reason
  to skip 5B. With AI analysis disabled, the application still works; only
  the opt-in AI features stop.
