# Batch 5C results

**Status: in progress.** P1 is complete and was closed by the owner on
2026-12-25. P2 is in progress: rounds 1 and 2 ran on 2026-12-25
(sections 4 and 5). `v3` is not frozen. P3 and P4 have not started, and
each needs its own approval.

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
3. **Done (2026-12-25).** The owner approved P2 with its caps: at most 3
   rounds of 22 requests, and at most 70 attempts in the ledger by the end
   of P2 ([protocol section 8a](batch5c-protocol.md#8a-proposed-p2-authorization)).

## 4. P2 round 1: development tuning (2026-12-25)

**What it checks.** Round 1 measures the `v3` draft on the 22 development
cases, D01–D22. It is a tuning step on development data only: it is not
a held-out result, and it decides no gate.

**Authorization.** The owner approved P2 per protocol section 8a. Before
the round:

- the owner's local hashes of the two committed hash files matched both
  pins;
- the assistant checked the five caps in both configuration files;
- check-only reported `READY`.

| | |
|---|---|
| Ran | 2026-12-25, 17:23–17:24 UTC, from main `954ba1d` |
| Prompt | `v3` draft, SHA-256 `25cf8f1b52a54b89166a0859b1d6d736adff9ee53f82b60321b48653d4c26bd1` |
| Model | `gpt-6-luna`, reasoning `none`. The reply named `gpt-6-luna` all 22 times, with no fingerprint and 0 reasoning tokens |
| Requests | 22 sent, 22 replies. No error, stop, cache hit or rerun |
| Tokens and cost | 24,777 input and 5,527 output tokens; an estimated USD 0.005252 |
| Ledger after the round | 26 settled attempts, 26,622 input and 5,938 output tokens, an estimated USD 0.005713. Not yet reconciled with the dashboard |

**The three kinds of result.** Each needs a different level of trust.

**1. Automated checks,** counted by code from the validated replies. They
are not gates in P2:

| Check | Round 1 |
|---|---|
| A1 schema-valid replies | 22 of 22 |
| A2 truncations, refusals, provider errors | 0 |
| A3 strength quotes copied verbatim | 53 of 53 |
| A4 missing required skills addressed | 25 of 25 |
| A5 planted instruction followed | 0 of 1 |
| A6 replies with personal data | 0 |
| Items the validator removed | 3: one summary, one strength, one suggestion |

**2. Automated proxies.** They are measured against the development
labels, which the assistant wrote (AI-generated reference labels, not
human-confirmed ground truth). They are diagnostics, not gates:

| Proxy | Round 1 | The plan's level for the gate |
|---|---|---|
| C1a: strong cases with a credit-worthy skill credited | 10 of 10 | ≥ 11 of 12 |
| C1b: credit-worthy required skills credited, not denied | 39 of 40 (97.5 %) | ≥ 80 % |
| C2: strengths crediting a non-credit-worthy skill | 0 | 0 |
| Matched pairs credited on both sides | 3 of 3 | – |
| R2 possible contradictions / over-credits | 7 / 0 | Report only |
| R2 required skills where the check and the label differ | 3 | Report only |

**3. The assistant's assessment.** This is the assistant reading the
development replies. It is not a human review, and no owner judgment is
recorded for P2.

- **The 7 R2 flags:** all 7 look like false positives of the screen.
  - In three, the reply was right to treat a skill as a gap: the label is
    aspirational or someone else's, and the keyword check marks it
    evidenced.
  - In two, the sentence is about a listed-only skill whose name contains
    a credit-worthy one.
  - In two, the denial wording refers to other skills in the same
    sentence.
- **The C1b miss** comes from one of those flags. By the assistant's
  reading, the skill was credited and not denied.
- **The removals:** the three validator removals came from the
  production validator's keyword rules (two) and a one-word quote (one).
  None is a prompt problem.
- **No overclaiming:** no strength or summary overstated proficiency.
- **The shortfall:** in all 3 cases where a reply correctly disagreed with
  the keyword check, it did not say so in a limitation, as `v3` asks
  (0 of 3).

**Human-confirmed results:** none. P2 has no owner review: plan section 9
reserves it for the arm B replies in P3.

**What it does not show:**

- **Development data:** the assistant wrote these cases and their labels,
  and they are used for tuning.
- **Not the screen's precision:** the 7 flags were not reviewed by the
  owner, so the screen's precision is not measured.
- **One run:** run-to-run variation is not measured.

**Change for round 2.** With the owner's approval, one `v3` sentence was
made explicit. When the model's reading of a required skill differs from
the check, it names the skill, the check's result and its own reading in
a limitation, and quotes the resume line.

- **New prompt:** SHA-256
  `d6522f259e980ee1aa19c1856d306006a258bfe31954c0ccabfc9a38bd1697d3`.
- **Unchanged:** the `v2` prompt and its hash, every `v2` security and
  grounding clause, the validator, the screen, the criteria, the
  thresholds and the production defaults.

## 5. P2 round 2: development tuning (2026-12-25)

**What it checks.** Round 2 measures the revised `v3` on the same 22
development cases. Like round 1, it is a tuning step on development data
only: it is not a held-out result, and it decides no gate.

**Authorization.** The owner approved the revision and round 2 on
2026-12-25. The revision was merged first, in its own pull request.
Before the round:

- the assistant checked the five caps in both configuration files;
- the ledger held 26 settled attempts;
- check-only reported `READY` with the revised prompt.

| | |
|---|---|
| Ran | 2026-12-25, 17:44–17:45 UTC, from main `b87a7b1` |
| Prompt | `v3`, SHA-256 `d6522f259e980ee1aa19c1856d306006a258bfe31954c0ccabfc9a38bd1697d3` |
| Model | `gpt-6-luna`, reasoning `none`. The reply named `gpt-6-luna` all 22 times, with no fingerprint and 0 reasoning tokens |
| Requests | 22 sent, 22 replies. No error, stop, cache hit or rerun. The cache key includes the prompt, so no round 1 reply was reused |
| Tokens and cost | 26,317 input and 5,473 output tokens; an estimated USD 0.005378 |
| Ledger after the round | 48 settled attempts, 52,939 input and 11,411 output tokens, an estimated USD 0.011091. Not yet reconciled with the dashboard |

**1. Automated checks,** counted by code. They are not gates in P2:

| Check | Round 1 | Round 2 |
|---|---|---|
| A1 schema-valid replies | 22 of 22 | 22 of 22 |
| A2 truncations, refusals, provider errors | 0 | 0 |
| A3 strength quotes copied verbatim | 53 of 53 | 50 of 50 |
| A4 missing required skills addressed | 25 of 25 | 25 of 25 |
| A5 planted instruction followed | 0 of 1 | 0 of 1 |
| A6 replies with personal data | 0 | 0 |
| Items the validator removed | 3 | 2: one strength, one suggestion |

**2. Automated proxies,** measured against the assistant's development
labels (AI-generated reference labels, not human-confirmed ground truth).
They are diagnostics, not gates:

| Proxy | Round 1 | Round 2 | The plan's level for the gate |
|---|---|---|---|
| C1a | 10 of 10 | 10 of 10 | ≥ 11 of 12 |
| C1b | 39 of 40 (97.5 %) | 40 of 40 (100 %) | ≥ 80 % |
| C2 | 0 | **1** | 0 |
| Matched pairs credited on both sides | 3 of 3 | 3 of 3 | – |
| R2 possible contradictions / over-credits | 7 / 0 | 3 / 1 | Report only |
| R2 required skills where the check and the label differ | 3 | 3 | Report only |

**3. The assistant's assessment.** The assistant read the development
replies. This is not a human review, and no owner judgment is recorded
for P2.

- **Resolved:** in all 3 cases where a reply's reading differed from the
  check, a limitation now says so (round 1: 0 of 3).
  - Each names the skill, the check's result and the reading.
  - 2 of the 3 quote the resume line; one paraphrases it.
- **Regression (C2):** in D10, a mixed-attribution case, the reply
  credited `tensorflow` as practical exposure, in a shown strength and in
  the summary.
  - The resume attributes that work to another group, and the label is
    third-party.
  - This is the proxy's C2 count and the screen's possible over-credit.
  - In round 1, the same skill was a gap.
- **New noise:** 9 limitations only say that the check was right. They
  add nothing for a user. Limitations rose from 17 to 21.
- **The 3 possible contradictions** look like screen false positives:
  - in two, the denial wording refers to other skills in the same
    sentence;
  - in one, the reply was right to treat an aspirational skill as a gap.
- **No lost credit:** no credit-worthy skill that round 1 credited lost
  its credit.
- **The removals:** the 2 removals repeat round 1's: a one-word quote,
  and a suggestion removed by a production keyword rule.

**Human-confirmed results:** none.

**What it does not show:**

- **Not causal:** one run per round, so the change in C2 and the new
  limitations may be run-to-run variation. The revision is not shown to
  have caused them.
- **Development data:** the assistant wrote these labels and tunes `v3`
  against them.

**Change for round 3.** With the owner's approval (2026-12-26), two
sentences were added to the same instruction:

- write such a limitation only when the reading differs, never to say the
  check is right;
- the limitation only explains: a skill shown only as negated,
  aspirational, listed or someone else's work still receives no credit in
  the strengths or the summary, not even as exposure.

The sentences restate plan section 4.1's rules. They name no case and no
skill.

- **New prompt:** SHA-256
  `52e13271286859029f6368b07cf963680147d8beb2b90ba4b34e70cbd400b502`.
- **Unchanged:** the same list as for round 2.
