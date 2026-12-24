# Batch 5C protocol: preflight and live steps

**Status: PROPOSED, offline.** No request has been sent, no key exists and
nothing is frozen. Each live phase needs the owner's explicit approval,
with its cap, given after this protocol is merged.

This document turns [batch5c-plan.md](batch5c-plan.md) into the steps the
owner runs. It adds no new criterion: the design, gates, budget and stop
rules are the plan's (sections 6–10). The limits are enforced in code
(`Batch5cProtocol`, `Batch5cLiveRun`). A configuration, ledger or order
that differs from them is refused before the key is read.

## 1. What must be in place, in order

| # | Prerequisite | Who | Status |
|---|---|---|---|
| 1 | This protocol merged | Owner | Pending |
| 2 | Prices checked again on OpenAI's pricing page (plan section 8) | Assistant, before P1 | Pending |
| 3 | A new OpenAI project and a restricted key (section 2) | Owner | Pending |
| 4 | The private folder and the two configuration files (section 3) | Owner | Pending |
| 5 | The offline dry run and the P1 check-only commands pass (section 4) | Owner | Pending |
| 6 | Approval of P1, with its cap (section 6) | Owner | Pending |
| 7 | The held-out cases written, labelled, validated and sealed, and the hash texts sent ([batch5c-case-authoring.md](batch5c-case-authoring.md) section 7) | Owner | Before P2 |
| 8 | The held-out commitment committed and pinned | Assistant, from the owner's hash texts only | Before P2 |

P1 does not need the held-out cases. P2 is refused until item 8 is done.

## 2. The OpenAI project and key

Create these in the OpenAI dashboard yourself. Never paste the key into a
chat, a file in the repository or a command line.

**A new project, for Batch 5C only.** Never reuse the Batch 4B or 5B
project or key.

- **Models allowed:** `gpt-6-luna` and `gpt-4o-mini` only. With the
  fallback design (plan section 8), `gpt-6-luna` only.
- **Project budget:** a hard limit at or below USD 0.30 (fallback:
  USD 0.20). A budget alert at a lower amount is useful but not required.
- **Data retention and API call logging:** check these settings. The
  application never sends `store`, so the project setting decides whether
  requests are stored. Synthetic data only.

**A restricted key in that project:**

- **Permissions:** the fewest that still allow Chat Completions. Every
  other permission set to none.
- **Expiry:** if the dashboard offers one, no later than 2027-01-14, when
  `gpt-4o-mini` shuts down. If the key expires, the batch ends (plan
  section 10). A new key needs a new setup check.
- **Where it lives:** the only line of
  `~/.resume-match-eval/batch5c/key/openai.key`, created owner-only.

**Report back,** without the key: the project name, the models allowed,
the hard limit, the key's permissions and expiry, and that the key file
exists with mode 600.

## 3. The private folder and configuration

Create the folder owner-only before anything else writes to it. The
`umask` makes every folder created owner-only; `mkdir -m 700 -p` would
apply the mode to the last folder only:

```bash
(umask 077 && mkdir -p ~/.resume-match-eval/batch5c/key)
```

```bash
ls -ld ~/.resume-match-eval/batch5c ~/.resume-match-eval/batch5c/key
```

Both lines must start with `drwx------`.

```bash
(umask 077 && pbpaste > ~/.resume-match-eval/batch5c/key/openai.key)
```

Copy the key to the clipboard from the dashboard first, then run the
second command, which writes it without showing it. Clear the clipboard
afterwards. Check the mode:

```bash
ls -l ~/.resume-match-eval/batch5c/key/openai.key
```

It must show `-rw-------`. The runner creates the `ledger`, `cache` and
`reports` folders itself, owner-only, and refuses if any private file is
readable by others or is a link. Check-only leaves an empty, owner-only
`ledger/ledger.json.lock`. It is not an attempt.

**Two configuration files,** one per model, sharing the ledger, cache and
reports. Write them with `umask 077`, in `~/.resume-match-eval/batch5c/`.
Replace `<you>` with your user name: paths must be absolute, and `~` and
`$HOME` are not expanded in a properties file.

`luna.properties`, for every `gpt-6-luna` step:

```properties
ai.live-evaluation=true
ai.live.protocol=batch5c
ai.live.batch5c.design=full
ai.budget.enabled=true
ai.budget.ledger-path=/Users/<you>/.resume-match-eval/batch5c/ledger/ledger.json
ai.budget.max-embedding-requests=0
ai.budget.max-embedding-input-tokens=0
# The approved phase's caps (section 6). P1:
ai.budget.max-chat-requests=4
ai.budget.max-total-requests=4
ai.budget.max-chat-input-tokens=32000
ai.budget.max-chat-output-tokens=2128
ai.budget.max-cost-usd=0.0062
ai.budget.allowed-base-urls=https://api.openai.com/v1
ai.budget.priced-models=gpt-6-luna,gpt-4o-mini
ai.budget.price.gpt-6-luna.input-usd-per-million=0.10
ai.budget.price.gpt-6-luna.output-usd-per-million=0.50
ai.budget.price.gpt-4o-mini.input-usd-per-million=0.15
ai.budget.price.gpt-4o-mini.output-usd-per-million=0.60
ai.live.key-file=/Users/<you>/.resume-match-eval/batch5c/key/openai.key
ai.live.cache-dir=/Users/<you>/.resume-match-eval/batch5c/cache
ai.live.report-dir=/Users/<you>/.resume-match-eval/batch5c/reports
ai.provider.max-attempts=1
chat.api.base-url=https://api.openai.com/v1
chat.api.model=gpt-6-luna
chat.api.reasoning-effort=none
chat.api.output-token-parameter=max_completion_tokens
chat.api.instruction-role=developer
chat.api.max-input-tokens=8000
chat.api.max-output-tokens=1000
analysis.response-format=json_schema
# Recorded owner decisions, changed only as section 5 says:
ai.live.batch5c.approved-reruns=0
ai.live.batch5c.unsettled-reconciled=0
```

`mini.properties` is the same file with two changes:

- `chat.api.model=gpt-4o-mini`;
- no `chat.api.reasoning-effort` line: `gpt-4o-mini` is not a reasoning
  model, and the runner refuses the setting for it.

Keep the two files identical otherwise. A test (`Batch5cProtocolDocTest`)
reads both templates from this document and checks them offline.

## 4. Check-only and the offline dry run

From the repository's `backend` folder. None of these sends a request or
reads the key file.

**The offline dry run** of every phase, against a local test server:

```bash
./mvnw test -Dtest='Batch5cDryRunTest,Batch5cProtocolTest'
```

**Check-only for a step**, here P1 `gpt-6-luna`:

```bash
./mvnw test -Dtest=Batch5cLiveRun -Drjm.live.config=/Users/<you>/.resume-match-eval/batch5c/luna.properties -Drjm.live.step=p1-schema-luna -Drjm.live.check-only=true
```

It prints what the step would send and the ledger ceiling, then one of:

- `READY: nothing else must happen first.`
- `NOT RUNNABLE YET:` and what must happen first: an earlier step, the
  held-out commitment, the freeze or the leak review.

A configuration or ledger problem refuses with `nothing was sent` and the
settings to fix. Never edit a setting to get around a refusal: report it
(plan section 10).

**A live step** is the same command without `-Drjm.live.check-only=true`,
run only after its approval. The report goes to the private `reports`
folder only.

## 5. The steps

| Step (`-Drjm.live.step=`) | File | Requests | Ledger may hold after | Runs only after |
|---|---|---|---|---|
| `p1-schema-luna` | `luna` | 2 | 2 | A new, empty ledger |
| `p1-schema-mini` | `mini` | 2 | 4 | `p1-schema-luna` passed |
| `p2-development` | `luna` | 22 per round, at most 3 rounds | 70 | P1; the held-out commitment pinned; `v3` not frozen |
| `p3-arm-a` | `luna` | 24 | 94 | P2 complete; `v3` frozen; the reveal verified; the leak review recorded |
| `p3-arm-b` | `luna` | 24 | 118 | Arm A complete, the same UTC date |
| `p3-arm-c` | `mini` | 24 | 142 | Arm B complete; `p1-schema-mini` passed; by 2027-01-10 |
| `p3-arm-d` | `mini` | 24 | 166 | Arm C complete; the same conditions |
| `p4-security` | `luna` | 27 | 193 | The design's last arm complete |

The ceilings are the full design's (plan section 8). With arms C and D
dropped after P1, set `ai.live.batch5c.design=full-cd-dropped`: P4 then
follows arm B, with ceilings 4, 70, 118 and 145.

**What the runner records.** A private, owner-only progress record,
`reports/batch5c-progress.json`, keeps:

- each step's outcome;
- each `v3` version P2 has used;
- the temporary errors.

It never holds model text. The ledger stays the record of every attempt
and its cost, and is never reset.

**Owner decisions recorded in the file:**

- `ai.live.batch5c.unsettled-reconciled`: the number of unsettled ledger
  attempts you have reconciled against the dashboard. A step refuses
  while the ledger holds a different number.
- `ai.live.batch5c.approved-reruns`: spare requests you have approved so
  far, at most 7 in all. Each needs a recorded temporary error (429, 5xx
  or timeout): 1 per error, or 2 for a P1 step, which sends both checks
  again.
- `ai.live.batch5c.leak-hits-reviewed`: before P3, the number of 8-word
  sequences the leak check found, once you have reviewed them.
- `ai.live.batch5c.design`: `full`, `full-cd-dropped` or `fallback`. The
  fallback is chosen before P1 and kept. Arms C and D, once dropped, stay
  dropped.

**Stops.** The runner ends the batch, and refuses every later step, after:

- an error that is not transient (a 4xx other than 429, a refusal, a
  truncation, an unexpected model);
- a refusal because the plan did not fit the remaining budget;
- a budget stop;
- a failed schema check;
- a runner failure.

The one exception is `p1-schema-mini`, whose failure drops arms C and D
and changes nothing else. A run that ended only with temporary errors may
be rerun once, with your approval. Plan section 10's other stops, and the
rule that arms C and D are dropped if the freeze comes after 2027-01-09,
are checked by the owner and the assistant before each phase.

## 6. Proposed P1 authorization

To be approved separately, after items 1–5 of section 1.

| | |
|---|---|
| Steps | `p1-schema-luna`, then `p1-schema-mini` |
| Requests | 4: per model, one minimal strict-schema request (64 output tokens) and, only if it passes, one full analysis request on a synthetic pair in no evaluation |
| Ledger ceilings | 2 after `p1-schema-luna`, 4 after `p1-schema-mini` |
| Caps in both files | 4 requests; 32,000 input and 2,128 output tokens; USD 0.0062 |
| Worst case | USD 0.0062 by the plan's bound; USD 0.00517 with the output caps actually sent |
| Expected | USD 0.001–0.0016 (plan section 8) |
| Spare requests | 0 (`approved-reruns=0`). A rerun after a temporary error needs a further approval |
| Prompt | P1 sends the frozen `v2` prompt's full request shape. No `v3` text is sent in P1 |
| What it decides | Whether both models accept the exact request shape: Chat Completions, a `developer` message, `max_completion_tokens`, the strict analysis schema and, for `gpt-6-luna`, `reasoning_effort=none`. If `gpt-4o-mini` refuses any part, arms C and D are dropped |
| Not authorized | P2 to P4, any rerun, any change to a prompt, threshold, setting or production default |

The caps fit inside the dashboard's USD 0.30 hard limit, and the plan's
whole-batch maximum of 200 requests and USD 0.30 is unchanged. Each later
phase raises the caps in both files to its own approved values, never
above that maximum.

## 7. Reporting

- **What reaches the repository:** counts, gate results and ledger totals
  only. Never model text, the ledger, a report or the key.
- **Private reports** stay in `~/.resume-match-eval/batch5c/reports`.
- **After each phase:** the ledger's attempts and estimated cost, matched
  against the dashboard. Any unsettled attempt is reconciled before the
  next step.
- **Owner judgments** are recorded only as the owner confirms them. An
  assistant assessment is never presented as human review.
- **At the end of the batch:** reconcile with the dashboard, then revoke
  the key.
