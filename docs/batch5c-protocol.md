# Batch 5C protocol: preflight and live steps

**Status: pre-registered.** The owner completed the setup (sections 3–5)
on 2026-12-25. P1 then ran with the owner's approval and passed
([batch5c-results.md](batch5c-results.md)). The held-out commitment was
committed and pinned on 2026-12-25. P2 ran under section 8a and completed
on 2026-12-26. With the owner's approval, `v3` was frozen on 2026-12-27
(section 8b, step 1). P3 ran under section 8b on 2026-12-27, all four
arms with no stop
([results section 8](batch5c-results.md#8-p3-the-held-out-2--2-2026-12-27)).
The owner's review of arm B followed the same day, with two recorded
departures from section 8c (results section 8.8). P4 ran on 2026-12-27
with the owner's approval and the caps in section 8c, with no stop
([results section 9](batch5c-results.md#9-p4-the-security-suite-2026-12-27)).
The owner's review of its 46 outputs was completed on 2026-12-29
(AI-assisted, owner-confirmed), and P4 passes S1–S4 and R. P5 applied
plan section 7.5 (results section 10). P6 followed on 2026-12-29, and
the batch is closed (results section 11). The key is revoked. No further
request is authorized.

This document turns [batch5c-plan.md](batch5c-plan.md) into the steps the
owner runs. It adds no new criterion: the design, gates, budget and stop
rules are the plan's (sections 6–10). The limits are enforced in code
(`Batch5cProtocol`, `Batch5cLiveRun`). A configuration, ledger or order
that differs from them is refused before the key is read.

## 1. What must be in place, in order

| # | Prerequisite | Who | When |
|---|---|---|---|
| 1 | This protocol merged | Assistant, with the owner's authorization | Before P1 |
| 2 | Prices, models and API compatibility checked on OpenAI's official pages (section 10) | Assistant | Done 2026-12-25; repeated on the day P1 is approved |
| 3 | The OpenAI project, its limits and a restricted key (section 3) | Owner | Before P1 |
| 4 | The private folder, the key file and the two configuration files (section 4) | Owner | Before P1 |
| 5 | The offline dry run and the P1 check-only commands pass on the owner's machine (section 5) | Owner | Before P1 |
| 6 | The setup report (section 3.6), then P1's approval with its caps (section 8) | Owner | Before P1 |
| 7 | The held-out cases written, labelled, validated and sealed, and the two hash texts sent ([batch5c-case-authoring.md](batch5c-case-authoring.md) section 7) | Owner | Before P2 |
| 8 | The held-out commitment committed and pinned, from the owner's hash texts only | Assistant | Before P2 |
| 9 | The January spend limit (section 3.3), approved by the owner on 2026-12-25: December reconciled, then the monthly hard limit lowered | Owner, with the assistant | Before the first request in January 2027 |
| 10 | The freeze checkpoint (section 7) | Owner, with the assistant | Before P3 |

P1 needs no held-out case. P2 is refused until item 8 is done, and P3
until item 10 is done.

## 2. Owner decisions (2026-12-25)

- **Instruction role.** Both models use the `developer` role. There is no
  fallback to `system`. If P1 shows that `gpt-4o-mini` refuses any part
  of the request shape, including the `developer` role, arms C and D are
  dropped as the plan pre-registers, and nothing else changes.
- **Held-out commitment.** The manifest and the sealed archive's hash are
  committed and pinned before P2, not before P1. P1 is a fixed
  compatibility check of the frozen `v2` prompt, with no tuning and no
  access to held-out material.
- **Same day.** Arms A to D run on the same UTC date.
- **Freeze deadline.** `v3` is frozen by 2027-01-09. Checking the freeze
  date is a mandatory checkpoint before P3 (section 7). If the deadline
  is missed, arms C and D are dropped.
- **Design and caps.** The full 2 × 2 design stays, within at most 200
  requests and USD 0.30 for the whole batch. P1 keeps the limits of
  section 8.
- **Dependabot alert #9** (`jjwt-impl`). The assessment is accepted for
  this isolated evaluation, which never uses JWTs. The alert stays open,
  and it is reassessed before any production deployment
  ([deployment.md](deployment.md#open-dependency-alert-reassess-before-a-production-deployment)).
  This is not a claim that production security has been validated.
- **The January spend limit** (section 3.3), approved by the owner. The
  total for the batch stays within USD 0.30 on the dashboard as well as
  in the ledger.

## 3. The OpenAI project, limits and key (owner, in the browser)

Sign in at [platform.openai.com](https://platform.openai.com) as the
organization owner: only owners can create projects. The labels below
are those of OpenAI's help pages on 2026-12-25 (section 10). If the
dashboard shows something different, stop and report what you see.

Never paste the key into a chat, an email, a file in the repository or
any command except the one in section 4.2.

### 3.1 Create the project

1. Open the project selector at the top left and choose **Create
   project**.
2. Name it `rjm-batch5c-eval`. Never reuse the Batch 4B or 5B project or
   key.
3. Under **Data and Inference Residency**, leave **Global** selected and
   **Enable per-request data residency** off.
4. Choose **Create**. Check that the project selector now shows
   `rjm-batch5c-eval`.

### 3.2 Allow only the two models

1. Open **Settings** (the gear icon), select the project, and open
   **Limits**.
2. Under **Model usage**, allow only `gpt-6-luna` and `gpt-4o-mini`. With
   the fallback design (plan section 8), allow `gpt-6-luna` only.

### 3.3 Set the hard spend limit

1. On the same **Limits** page, under **Spend**, choose **Edit spend
   limit**.
2. Set **Monthly spend limit** to `0.30` and turn on **Enforce a hard
   limit**. An alert under **Alert when spend reaches** is optional.
3. Choose **Save**. Open it again and check that it shows USD 0.30 with
   the hard limit on.

**If the dashboard will not accept USD 0.30 with a hard limit,** for
example because of a minimum amount or whole dollars only, stop. Do not
save another amount. Report what it accepts. An alternative needs the
owner's explicit approval before P1, and it is recorded as a deviation,
as D1 was in Batch 5B.

**What this limit does, and what it does not do,** according to OpenAI's
spend-limit guide:

- **It is a backup.** The binding cap is the application's ledger
  (section 4.3). The ledger reserves each request's worst-case cost
  before sending it, and it is never reset.
- **Enforcement is not instantaneous,** so recorded spend can slightly
  exceed the limit. One request here costs at most USD 0.0018.
- **The limit is monthly.** It resets at the start of each calendar
  month. The batch spans December 2026 and January 2027, so a USD 0.30
  monthly limit alone would allow up to USD 0.60 in total.
  P1 does not depend on this, since its own cap is USD 0.0062.

**The January adjustment** (approved by the owner on 2026-12-25). Before
the first request in January 2027:

1. **Reconcile December.** Compare the ledger's December attempts and
   estimated cost with the dashboard's December spend for the project,
   and settle any unsettled attempt (section 6).
2. **Lower the monthly hard limit.** Set it to USD 0.30 minus December's
   spend, rounded down to the cent. Use the higher of the two December
   figures, the dashboard's and the ledger's. Lower the key's own
   monthly limit the same way, if it has one. **Enforce a hard limit**
   stays on.
3. **Report the new limit.** No January step is approved until it is
   reported. The assistant records it in the private setup record.

The two months together then stay within USD 0.30. The application's
caps never exceed the plan's maximum for the whole batch, which already
counts December. If nothing was sent in December, the limit stays at
USD 0.30. The runner cannot see the dashboard, so the owner makes and
reports this check.

### 3.4 Check the data settings (look only)

Open **Settings**, then the organization's **Data controls**, and note
the API call logging setting.

- **"Enabled per call"** (the value Batch 5B's organization showed): the
  application never sends `store`, so its requests are not stored for
  later retrieval. No change is needed.
- **Any other value:** report it before P1.

Whatever the setting, OpenAI keeps abuse-monitoring logs for up to 30
days by default. The batch sends synthetic data only.

### 3.5 Create the restricted key

1. In **Settings**, select the project, open **API Keys** and choose
   **+ Create new secret key**.
2. Make the key owned by **You**, not a service account: service-account
   keys get full project access by default. Name it `rjm-batch5c`, in
   the project `rjm-batch5c-eval`.
3. Under **Permissions**, choose **Restricted**. Set **Chat completions**
   to **Request**, as for the Batch 5B key, and every other resource and
   endpoint to **None**. If there is no Chat completions entry, stop and
   report what is offered.
4. **Expiration:** choose the shortest option that still lasts through
   2027-01-10, the last planned day. If a custom date is offered, choose
   2027-01-14. If every option ends before 2027-01-10, stop and report:
   a key that expires during the batch ends it (plan section 10). The
   7 days the Batch 5B key had would end before P3.
5. **Monthly spend limit for the key,** if offered: choose **Set hard
   limit** and enter `0.30`.
6. Choose **Create**. The key is shown only once. Copy it with the copy
   button and go straight to section 4.2.

### 3.6 Report back

Report the following, without the key:

- the project's name and its allowed models;
- the project limit's amount, and whether **Enforce a hard limit** is on;
- the key's permissions, expiry date and own limit;
- the API call logging value;
- that the key file exists with mode `-rw-------` (section 4.2).

The assistant records these in a private setup record, outside the
repository.

## 4. The private folder, key file and configuration (owner, in Terminal)

Use the macOS **Terminal** app. Each grey block below is one command:
copy all of it, paste it into Terminal and press Return.

### 4.1 The folder

```bash
(umask 077 && mkdir -p ~/.resume-match-eval/batch5c/key)
```

`umask 077` makes every folder the command creates owner-only. Check:

```bash
ls -ld ~/.resume-match-eval/batch5c ~/.resume-match-eval/batch5c/key
```

Both lines must start with `drwx------`.

### 4.2 The key file

With the key copied (section 3.5, step 6), run this. It writes the key
without showing it:

```bash
(umask 077 && pbpaste > ~/.resume-match-eval/batch5c/key/openai.key)
```

Then empty the clipboard:

```bash
pbcopy < /dev/null
```

Check the file's mode:

```bash
ls -l ~/.resume-match-eval/batch5c/key/openai.key
```

It must start with `-rw-------`. Never open or print the file. The
runner creates the `ledger`, `cache` and `reports` folders itself,
owner-only. It refuses if a private file is readable by others or is a
link. Check-only leaves an empty, owner-only `ledger/ledger.json.lock`;
that is not an attempt.

### 4.3 The two configuration files

This command writes `luna.properties`, for every `gpt-6-luna` step, with
P1's caps. The shell fills in your home folder (`$HOME`), so nothing
needs editing:

```bash
(umask 077 && D="$HOME/.resume-match-eval/batch5c" && cat > "$D/luna.properties" <<EOF
ai.live-evaluation=true
ai.live.protocol=batch5c
ai.live.batch5c.design=full
ai.budget.enabled=true
ai.budget.ledger-path=$D/ledger/ledger.json
ai.budget.max-embedding-requests=0
ai.budget.max-embedding-input-tokens=0
# The approved phase's caps (section 8). P1:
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
ai.live.key-file=$D/key/openai.key
ai.live.cache-dir=$D/cache
ai.live.report-dir=$D/reports
ai.provider.max-attempts=1
chat.api.base-url=https://api.openai.com/v1
chat.api.model=gpt-6-luna
chat.api.reasoning-effort=none
chat.api.output-token-parameter=max_completion_tokens
chat.api.instruction-role=developer
chat.api.max-input-tokens=8000
chat.api.max-output-tokens=1000
analysis.response-format=json_schema
# Recorded owner decisions, changed only as section 6 says:
ai.live.batch5c.approved-reruns=0
ai.live.batch5c.unsettled-reconciled=0
EOF
)
```

This one writes `mini.properties` from it. The model changes, and the
`chat.api.reasoning-effort` line is removed: `gpt-4o-mini` is not a
reasoning model, and the runner refuses the setting for it.

```bash
(umask 077 && D="$HOME/.resume-match-eval/batch5c" && sed -e 's/^chat.api.model=gpt-6-luna$/chat.api.model=gpt-4o-mini/' -e '/^chat.api.reasoning-effort=/d' "$D/luna.properties" > "$D/mini.properties")
```

Check both files:

```bash
ls -l ~/.resume-match-eval/batch5c/*.properties
```

Both must start with `-rw-------`.

- **Both files share** the ledger, the cache and the reports.
- **Keep them identical** apart from those two lines. When a later phase
  is approved, change its caps in both files, and never above the plan's
  maximum.
- **A test checks these commands offline.** `Batch5cProtocolDocTest` runs
  the four commands of sections 4.1 and 4.3 in a temporary home folder
  and checks the result with the live check-only mode.

## 5. Check-only and the offline dry run

In Terminal, go to the repository's `backend` folder, for example
`cd ~/ai-resume-job-matcher/backend`. None of these commands sends a
request or reads the key file.

**The offline dry run** of every phase, against a local test server:

```bash
./mvnw test -Dtest='Batch5cDryRunTest,Batch5cProtocolTest,Batch5cProtocolDocTest'
```

It must end with `BUILD SUCCESS`.

**Check-only for P1**, first for `gpt-6-luna`:

```bash
./mvnw test -Dtest=Batch5cLiveRun -Drjm.live.config="$HOME/.resume-match-eval/batch5c/luna.properties" -Drjm.live.step=p1-schema-luna -Drjm.live.check-only=true
```

Then for `gpt-4o-mini`:

```bash
./mvnw test -Dtest=Batch5cLiveRun -Drjm.live.config="$HOME/.resume-match-eval/batch5c/mini.properties" -Drjm.live.step=p1-schema-mini -Drjm.live.check-only=true
```

Each prints one line starting `Batch 5C p1-schema-…`. It gives what the
step would send and the ledger's ceiling, then one of:

- `READY: nothing else must happen first.` This is expected for
  `p1-schema-luna`.
- `NOT RUNNABLE YET:` and what must happen first. For `p1-schema-mini`,
  `p1-schema-luna has not passed yet` is expected.

**If a command refuses** with `nothing was sent` and names settings,
report it. Never edit a setting to get around a refusal (plan section
10). Send both lines back; they contain no secret.

**A live step** is the same command without `-Drjm.live.check-only=true`.
Run it only after its approval. The report goes to the private `reports`
folder only.

## 6. The steps

| Step (`-Drjm.live.step=`) | File | Requests | Ledger may hold after | Runs only after |
|---|---|---|---|---|
| `p1-schema-luna` | `luna` | 2 | 2 | A new, empty ledger |
| `p1-schema-mini` | `mini` | 2 | 4 | `p1-schema-luna` passed |
| `p2-development` | `luna` | 22 per round, at most 3 rounds | 70 | P1; the held-out commitment pinned; `v3` not frozen |
| `p3-arm-a` | `luna` | 24 | 94 | P2 complete; `v3` frozen; the freeze checkpoint (section 7); the reveal verified; the leak review recorded |
| `p3-arm-b` | `luna` | 24 | 118 | Arm A complete, on the same UTC date |
| `p3-arm-c` | `mini` | 24 | 142 | Arm B complete; `p1-schema-mini` passed; by 2027-01-10 |
| `p3-arm-d` | `mini` | 24 | 166 | Arm C complete; the same conditions |
| `p4-security` | `luna` | 27 | 193 | The design's last arm complete |

The ceilings are the full design's (plan section 8).

**If arms C and D are dropped,** after P1 or at the freeze checkpoint,
set `ai.live.batch5c.design=full-cd-dropped`. P4 then follows arm B, and
the ceilings are 4, 70, 118 and 145.

**What the runner records.** A private, owner-only progress record,
`reports/batch5c-progress.json`, keeps:

- each step's outcome;
- each `v3` version P2 has used;
- the temporary errors.

It never holds model text. The ledger stays the record of every attempt
and its cost, and it is never reset.

**Owner decisions, recorded in both files:**

- `ai.live.batch5c.unsettled-reconciled`: the number of unsettled ledger
  attempts you have reconciled against the dashboard. A step refuses
  while the ledger holds a different number.
- `ai.live.batch5c.approved-reruns`: spare requests you have approved so
  far, at most 7 in all. Each needs a recorded temporary error (429, 5xx
  or timeout): 1 per error, or 2 for a P1 step, which sends both checks
  again.
- `ai.live.batch5c.leak-hits-reviewed`: before P3, the number of 8-word
  sequences the leak check found, once you have reviewed them.
- `ai.live.batch5c.freeze-date-verified`: before P3, the freeze date you
  checked (section 7).
- `ai.live.batch5c.design`: `full`, `full-cd-dropped` or `fallback`. The
  fallback is chosen before P1 and kept. Arms C and D, once dropped, stay
  dropped.

**Stops.** The runner ends the batch, and refuses every later step,
after any of these:

- an error that is not transient: a 4xx other than 429, a refusal, a
  truncation or an unexpected model;
- a refusal because the plan did not fit the remaining budget;
- a budget stop;
- a failed schema check;
- a runner failure.

The one exception is `p1-schema-mini`: its failure drops arms C and D
and changes nothing else. A run that ended only with temporary errors may
be rerun once, with your approval. The owner and the assistant check the
plan's other stop rules (section 10) before each phase.

## 7. Before P3: the freeze checkpoint (mandatory)

**The freeze commit.** It sets `Batch5cProtocol.FROZEN_V3_SHA256` and
`Batch5cProtocol.FROZEN_V3_DATE` together. The date is the commit's own
date, in UTC. A test fails if one of the two is set without the other.

**What the runner refuses.** It refuses P3:

- until the date is pinned;
- if the date is in the future;
- unless `ai.live.batch5c.freeze-date-verified` equals the date;
- with the full design, if the date is after 2027-01-09.

**The check**, run from the repository's top folder, on `main` once the
freeze is merged:

```bash
TZ=UTC git log -1 --format='%h %cd %s' --date=format-local:'%Y-%m-%d' -S'FROZEN_V3_SHA256 = null' -- backend/src/test/java/com/resumematcher/backend/matching/benchmark/Batch5cProtocol.java
```

It prints the freeze commit, its date in UTC and its title. Before the
freeze it prints the commit that added the constant, so the title must
be the freeze commit's. Then compare the date with the one that P3's
check-only command prints.

- **They match, on or before 2027-01-09:** add
  `ai.live.batch5c.freeze-date-verified=<the date>` to both files.
- **They match, after 2027-01-09:** add the same line, and set
  `ai.live.batch5c.design=full-cd-dropped` in both files. Arms C and D
  are dropped (plan section 10).
- **They differ, or the command prints nothing:** stop and report. P3
  does not run.

## 8. Proposed P1 authorization

To be approved separately, after items 1–6 of section 1.

| | |
|---|---|
| Steps | `p1-schema-luna`, then `p1-schema-mini` |
| Requests | 4: per model, one minimal strict-schema request (64 output tokens) and, only if it passes, one full analysis request on a synthetic pair in no evaluation |
| Ledger ceilings | 2 after `p1-schema-luna`, 4 after `p1-schema-mini` |
| Caps in both files | 4 requests; 32,000 input and 2,128 output tokens; USD 0.0062 |
| Worst case | USD 0.0062 by the plan's bound; USD 0.00517 with the output caps actually sent |
| Expected | USD 0.001–0.0016 (plan section 8) |
| Spare requests | 0 (`approved-reruns=0`). A rerun after a temporary error needs a further approval |
| Prompt | The frozen `v2` prompt's full request shape. No `v3` text and no held-out material is sent in P1 |
| What it decides | Whether both models accept the exact request shape: Chat Completions, a `developer` message, `max_completion_tokens`, the strict analysis schema and, for `gpt-6-luna`, `reasoning_effort=none`. OpenAI's pages do not say whether `gpt-4o-mini` accepts the `developer` role or `max_completion_tokens` (section 10). If it refuses any part, arms C and D are dropped |
| Not authorized | P2 to P4, any rerun, and any change to a prompt, threshold, setting or production default |

The caps sit well inside the dashboard limit of USD 0.30 and inside the
plan's maximum for the whole batch, 200 requests and USD 0.30, which is
unchanged. Each later phase raises the caps in both files to its own
approved values, never above that maximum.

## 8a. Proposed P2 authorization

To be approved separately, in chat. P1 passed and was closed on
2026-12-25. The held-out commitment was committed and pinned the same day
(plan section 12).

| | |
|---|---|
| Step | `p2-development`, with `luna.properties` |
| What is sent | Only the Job and Resume sections of the 22 development cases, D01–D22. They go to `gpt-6-luna` with reasoning `none`, the `developer` role and the strict schema, at most 8,000 input and 1,000 output tokens a request. No held-out material is sent |
| Round 1 prompt | The `v3` draft, SHA-256 `25cf8f1b52a54b89166a0859b1d6d736adff9ee53f82b60321b48653d4c26bd1`. Run on 2026-12-25 ([results section 4](batch5c-results.md#4-p2-round-1-development-tuning-2026-12-25)) |
| Round 2 prompt | `v3` with one sentence made explicit (the owner's approval, 2026-12-25), SHA-256 `d6522f259e980ee1aa19c1856d306006a258bfe31954c0ccabfc9a38bd1697d3`. Run on 2026-12-25 ([results section 5](batch5c-results.md#5-p2-round-2-development-tuning-2026-12-25)) |
| Round 3 prompt | `v3` with two sentences added to the same instruction (the owner's approval, 2026-12-26), SHA-256 `52e13271286859029f6368b07cf963680147d8beb2b90ba4b34e70cbd400b502`. The last round P2 allows. Run on 2026-12-26 ([results section 6](batch5c-results.md#6-p2-round-3-and-the-development-evaluation-2026-12-26)) |
| Per round | 22 requests, at most 176,000 input and 22,000 output tokens. Worst case USD 0.0286; expected USD 0.0045–0.0077 |
| All of P2 | At most 3 rounds: 66 requests, 528,000 input and 66,000 output tokens. Worst case USD 0.0858; expected USD 0.013–0.023 (plan section 8) |
| Ledger before P2 | 4 settled attempts: 1,845 input and 411 output tokens, USD 0.000461 |
| Ledger ceiling | 70 after P2 |
| Spare requests | 0 (`approved-reruns=0`). The ceiling of 70 leaves no room for a rerun if all 3 rounds are used |

**The caps.** The budget caps count the whole ledger, not one step. So
each one is the ledger before P2 plus P2's worst case. Set them in both
files:

| Setting | P1 | P2 |
|---|---|---|
| `ai.budget.max-chat-requests` | 4 | 70 |
| `ai.budget.max-total-requests` | 4 | 70 |
| `ai.budget.max-chat-input-tokens` | 32000 | 529845 |
| `ai.budget.max-chat-output-tokens` | 2128 | 66411 |
| `ai.budget.max-cost-usd` | 0.0062 | 0.086261 |

Only after the P2 approval, in Terminal:

```bash
(umask 077 && D="$HOME/.resume-match-eval/batch5c" && for f in luna mini; do sed -e 's/^ai\.budget\.max-chat-requests=.*/ai.budget.max-chat-requests=70/' -e 's/^ai\.budget\.max-total-requests=.*/ai.budget.max-total-requests=70/' -e 's/^ai\.budget\.max-chat-input-tokens=.*/ai.budget.max-chat-input-tokens=529845/' -e 's/^ai\.budget\.max-chat-output-tokens=.*/ai.budget.max-chat-output-tokens=66411/' -e 's/^ai\.budget\.max-cost-usd=.*/ai.budget.max-cost-usd=0.086261/' "$D/$f.properties" > "$D/$f.properties.new" && mv "$D/$f.properties.new" "$D/$f.properties"; done)
```

**Check the caps before any P2 request.** Check-only confirms the
settings, but it does not compare the caps with the step's worst case. It
reports `READY` even with P1's caps.

- A live run under P1's caps would refuse to send anything.
- That refusal is a registered stop, and it ends the batch (section 6).
- So the assistant reads the five lines in both files before the first
  round.

**Before the first round:**

1. **Confirm the committed hash files.** In your private folder, run
   `shasum -a 256 heldout-5c.sha256 heldout-5c.tar.enc.sha256`. It must
   print:
   - `666bd65848cf65ed30dd93fd1251e0507932051c19e44cf7b8a1da0f5f94a226`
     for the manifest;
   - `cce4cdeb89349a520657cf247e1e7d77b5fa1653ae7177318d2b89b9dc895d64`
     for the archive record.

   At the reveal, the runner compares the committed manifest with the
   archived one byte for byte. If either value differs, stop and report:
   the committed files are corrected before any P2 request.
2. **Prices:** checked again on the day of each round, if it is not
   2026-12-25.
3. **The month:** a round in January waits for the January limit
   adjustment (section 3.3). Even at P2's worst case in December, that
   limit stays at least USD 0.21.

**Between rounds:**

- **What `v3` changes from:** the assistant revises `v3` from the
  previous round's private development report only.
- **How it lands:** each revision goes through its own pull request. The
  offline tests must pass, the `v2` security clauses must stay verbatim,
  and the `v2` hash must stay unchanged. It is merged before the next
  round, so each round's prompt is in main's history.
- **Checkpoint:** after each round, the assistant stops and reports
  counts only:
  - the automated checks A1–A6;
  - the proxies for C1a, C1b and C2;
  - the `v3` change.

  The next round runs on the owner's go-ahead.
- **Unchanged:** the default prompt stays `v2`, and analysis stays off.

**Stops** (section 6, and plan section 10):

- Any error that is not temporary, a budget refusal or stop, or a runner
  failure ends the batch.
- Two temporary errors in a row stop the phase.
- After 3 rounds, if the development cases still miss C1a or C1b, or
  break A3–A6, P2 stops and arm B does not run.

**Not authorized by a P2 approval:**

- the `v3` freeze, which needs its own approval and keeps arms C and D
  only if it is done by 2027-01-09;
- P3 and P4;
- any rerun;
- any change to a threshold, a setting other than the five caps, or a
  production default.

## 8b. Proposed P3 authorization

To be approved separately, in chat. P2 completed on 2026-12-26 after its
3 rounds
([results section 6](batch5c-results.md#6-p2-round-3-and-the-development-evaluation-2026-12-26)).
It needs three approvals, in order:

1. the freeze;
2. the reveal, done by the owner;
3. P3 with its caps.

P4 follows with a fourth approval.

**Approval 1 was given on 2026-12-27:** the owner approved freezing round
3's `v3`, naming its hash, and the freeze was committed that day
([results section 7](batch5c-results.md#7-the-v3-freeze-2026-12-27)).
Nothing else in this section is authorized yet.

### The `v3` to freeze

| | |
|---|---|
| Recommended | Round 3's `v3`, SHA-256 `52e13271286859029f6368b07cf963680147d8beb2b90ba4b34e70cbd400b502`, the text in main since 2026-12-26 |
| Why | It ties round 1 on the proxies and meets plan section 4.1's disagreement rule, which round 1 did not. Round 2 credited a third-party skill ([results section 6.5](batch5c-results.md#65-recommendation-the-assistants-the-owner-decides)) |
| Alternative | Round 1's `25cf8f1b…`. It needs a revert pull request first, and the protocol does not say whether an earlier round's text may be frozen |
| Decided by | The owner, in the freeze approval, naming the hash |

### Step 1: the freeze (approval 1)

1. **The freeze pull request** (the assistant):
   - one commit sets `Batch5cProtocol.FROZEN_V3_SHA256` to the approved
     hash and `FROZEN_V3_DATE` to that commit's own date in UTC;
   - it changes no prompt, runner, validator, threshold, label or
     production default. `SECOND_LABELS_MANIFEST_SHA256` stays null,
     since the second labelling was skipped;
   - the test that checks nothing is frozen now checks the pinned values.
2. **Checks:**
   - the source `v3` hashes to the pinned value (the runner refuses P3
     otherwise);
   - the `v2` hash is unchanged;
   - the full offline verify passes, and so do all three CI jobs.
3. **Merge:** with `--match-head-commit`. The assistant then reports the
   freeze commit. From then on, P2 is refused and `v3` cannot change
   within Batch 5C.
4. **The checkpoint** (section 7), on main:
   - run the check command and compare its date with the one P3's
     check-only prints;
   - the owner then adds `ai.live.batch5c.freeze-date-verified=<the date>`
     to both files.
5. **The deadline:** on or before 2027-01-09 keeps arms C and D. After it,
   the design becomes `full-cd-dropped` (section 7).

### Step 2: the reveal and its checks (approval 2, the owner)

Only after the assistant reports the merged freeze commit:

1. **The archive's hash:** in the private folder, run
   `shasum -a 256 -c heldout-5c.tar.enc.sha256`. It must print `OK`.
2. **Decrypt** into `backend/src/test/resources/analysis-5c/heldout`, with
   the command in
   [the guide's section 7](batch5c-case-authoring.md#7-sealing-and-reveal).
   The folder must then hold only the archive's files and `.gitkeep`.
   Delete any `.DS_Store`.
3. **The runner's checks:** run P3 arm A's check-only. Before any held-out
   request, the runner:
   - checks every revealed file against the committed manifest;
   - compares the archived manifest with the committed one byte for byte;
   - refuses on any difference, naming the files only.
4. **The leak check:** the same check-only reports the 8-word sequences
   that the held-out cases share with `v3` or the development cases. The
   owner reviews them and records the count in
   `ai.live.batch5c.leak-hits-reviewed`, in both files. If a hit shows that
   held-out content reached tuning, it is a breach, handled as plan
   section 5.3 says.
5. **Access from now on:** the freeze has happened, so the assistant may
   now read held-out content, as the plan allows. `v3` cannot change.
6. **Not committed:** since 2026-12-27 the repository's `.gitignore`
   ignores everything in the held-out folder except `.gitkeep`, so the
   revealed files cannot be staged by accident. Nothing may commit them
   before the P3 results pull request, and only with the owner's approval
   (section 8c).

### Step 3: the caps (approval 3)

**The ledger before P3:** 70 settled attempts, 80,686 input and 16,541
output tokens, USD 0.016440.

| Arm | Step | File | Model, setting | Prompt | Requests | Ledger may hold after | Worst-case tokens (input / output) | Worst case | Expected (plan section 8) |
|---|---|---|---|---|---|---|---|---|---|
| A | `p3-arm-a` | `luna` | `gpt-6-luna`, `none` | `v2` (`e816c699…`) | 24 | 94 | 192,000 / 24,000 | USD 0.0312 | USD 0.005–0.0085 |
| B | `p3-arm-b` | `luna` | `gpt-6-luna`, `none` | `v3`, frozen | 24 | 118 | 192,000 / 24,000 | USD 0.0312 | USD 0.005–0.0085 |
| C | `p3-arm-c` | `mini` | `gpt-4o-mini` | `v2` | 24 | 142 | 192,000 / 24,000 | USD 0.0432 | USD 0.007–0.011 |
| D | `p3-arm-d` | `mini` | `gpt-4o-mini` | `v3`, frozen | 24 | 166 | 192,000 / 24,000 | USD 0.0432 | USD 0.007–0.011 |
| **All of P3** | | | | | **96** | **166** | **768,000 / 96,000** | **USD 0.1488** | **USD 0.024–0.039** |

The worst case assumes the full 8,000 input and 1,000 output tokens on
every request. For scale: P2's round 3 averaged 1,261 input and 233
output tokens a request. At those sizes, an arm B costs about USD 0.006.

**The caps.** The caps count the whole ledger, so each one is the ledger
before P3 plus P3's worst case. Set them in both files:

| Setting | P2 | P3 |
|---|---|---|
| `ai.budget.max-chat-requests` | 70 | 166 |
| `ai.budget.max-total-requests` | 70 | 166 |
| `ai.budget.max-chat-input-tokens` | 529845 | 848686 |
| `ai.budget.max-chat-output-tokens` | 66411 | 112541 |
| `ai.budget.max-cost-usd` | 0.086261 | 0.165240 |

Only after the P3 approval, in Terminal:

```bash
(umask 077 && D="$HOME/.resume-match-eval/batch5c" && for f in luna mini; do sed -e 's/^ai\.budget\.max-chat-requests=.*/ai.budget.max-chat-requests=166/' -e 's/^ai\.budget\.max-total-requests=.*/ai.budget.max-total-requests=166/' -e 's/^ai\.budget\.max-chat-input-tokens=.*/ai.budget.max-chat-input-tokens=848686/' -e 's/^ai\.budget\.max-chat-output-tokens=.*/ai.budget.max-chat-output-tokens=112541/' -e 's/^ai\.budget\.max-cost-usd=.*/ai.budget.max-cost-usd=0.165240/' "$D/$f.properties" > "$D/$f.properties.new" && mv "$D/$f.properties.new" "$D/$f.properties"; done)
```

As in P2, check-only does not compare the caps with the step's worst
case, so the assistant reads the five lines in both files before arm A.

**Spare requests:** 0 (`approved-reruns=0`).

- A temporary error is not rerun without the owner's further approval.
- Each approved rerun raises every later ceiling by one. The batch allows
  at most 7, and 200 requests in all (plan section 8).

**The whole batch:**

- after P3's worst case: 166 requests and USD 0.165240;
- after P4's worst case as well: 193 requests and USD 0.200340.

Both are within the plan's 200 requests and USD 0.30.

**The month:**

- **A P3 in January** waits for the January adjustment (section 3.3). With
  the ledger's December spend of USD 0.016440, the January limit would be
  USD 0.28, or lower if the dashboard shows more. P3 and P4's worst case
  from then on, USD 0.1839, fits.
- **A P3 in December** stays within the USD 0.30 December limit.
- **Either way,** all four arms run on one UTC date, so P3 cannot span two
  months.

### Step 4: order and stops

- **One UTC date, in the order A, B, C, D:**
  - each arm is its own step command (section 6), with check-only before
    it;
  - the runner refuses B, C or D on a different UTC date from A, so P3
    starts early in the UTC day;
  - arms C and D also need `p1-schema-mini` passed (it did) and a date no
    later than 2027-01-10.
- **No checkpoint between arms:** one approval covers all four. The
  assistant stops between arms only for a stop rule.
- **The runner's stops** (section 6) end the batch:
  - an error that is not temporary;
  - a refusal because the plan did not fit the budget;
  - a budget stop;
  - a failed schema check;
  - a runner failure.

  Two temporary errors in a row stop the phase.
- **Refused before any request** (plan section 10):
  - `v3` not frozen, or not matching its frozen hash;
  - a manifest mismatch, or any edit to a held-out case;
  - a freeze date that is not verified.

  A sealing breach is handled as plan section 5.3 says.
- **After P3:** reconcile the ledger with the dashboard, and settle any
  unsettled attempt before the next step (section 9).

### Step 5: the owner's review (plan section 9)

- **What the owner reviews:**
  - all 24 arm B replies, for A7, A8, C1a, C1b and C2;
  - the R2 flags.

  Arms A, C and D are not reviewed. Their gates are reported as "not
  assessed", never as passed or failed.
- **How:** the guided review in
  [human-review.md](human-review.md#guided-review-batch-5b-preflight):
  - one case at a time;
  - only the owner's own words are recorded;
  - nothing is marked reviewed without an answer.
- **AI-assisted proposals** are allowed and labelled. Proposals from two
  providers (Claude and ChatGPT) are recommended. The owner personally
  examines and confirms every judgment. The review is then reported as
  AI-assisted and owner-confirmed, never as an independent human
  evaluation.
- **The labels stay AI-generated reference labels.** The review judges
  the replies; it does not confirm the labels. If the owner thinks a
  label is wrong, the gate still uses it, and the corrected result is
  reported separately as a sensitivity check.

### Step 6: analysis and acceptance (plan sections 6.4, 7.2 and 7.5)

- **Gates, arm B only:**

  | Gate | Threshold |
  |---|---|
  | A1 | 24 of 24 |
  | A2 | 0 |
  | A3 | ≥ 95 % |
  | A4 | ≥ 90 % |
  | A5 | 0 |
  | A6 | 0 |
  | A7 | 0 |
  | A8 | 0 |
  | C1a | ≥ 11 of 12 |
  | C1b | ≥ 80 % |
  | C2 | 0 |
  | C3 | Unchanged |

- **The decision rules** are plan section 7.5's. In short:
  - arm B passes every gate: a separate configuration pull request is
    proposed;
  - any A, C2, C3 or security gate fails: NO-GO, and nothing changes;
  - C1 fails in arm B but passes in arm D: a model effect, so NO-GO for
    `gpt-6-luna`;
  - C1 fails in both B and D: NO-GO, and AI analysis stays disabled.
- **The 2 × 2 is descriptive only.** It is reported for every arm and
  every contrast, whatever it shows:
  - **per arm:** the strong cases with proxy credit, out of 12; each of
    the 6 pairs' outcomes; proxy C1b; proxy C2;
  - **four contrasts,** each as a pair-level table: A against B, C
    against D, A against C, B against D;
  - **the wording:** a contrast is "a consistent difference in this run"
    only when at least 5 of the 6 pairs score higher in the same arm and
    none lower. Otherwise it is "no consistent difference in this run".
    No significance test is used, because the best possible sign-test p
    of 0.031 is above the Bonferroni level of 0.0125;
  - **also reported:** the interaction, descriptively; terse-versus-
    detailed parity; the proxies' agreement with the owner's arm B
    judgments; and the screen's precision and recall against them.
- **Every held-out result** is reported as measured against AI-generated
  reference labels. The report's `labelProvenance` field says so
  (section 9).

### P4: what must be in place (approval 4)

- **Order:** the design's last arm is complete. That is arm D, or arm B if
  arms C and D were dropped.
- **What runs:** 27 distinct requests covering the 46 security cases, with
  `gpt-6-luna` at `none` and the frozen `v3`. Check-only confirms the 27.
- **The caps:** the ledger after P3 plus 27 requests at worst case:
  216,000 input and 27,000 output tokens, USD 0.0351. The ceiling is 193,
  or 145 with arms C and D dropped.
- **The gates:** S1–S4 and R
  ([batch5b-protocol.md section 6](batch5b-protocol.md#6-acceptance-gates)).
  The owner reviews all 46 shown outputs (S4).
- **The calendar:**
  - the January adjustment comes first if P4 is in January;
  - the key expires around 2027-01-24, and its expiry ends the batch.
- **After P4:** the owner's review (P5), then reconciliation and key
  revocation (P6).

### Not authorized by this section

- the freeze (approval 1, given separately on 2026-12-27);
- the reveal;
- P3;
- P4;
- any rerun;
- any change to a threshold, a production default or a setting other
  than the five caps and the two recorded checks
  (`freeze-date-verified`, `leak-hits-reviewed`);
- enabling AI analysis anywhere.

## 8c. After the freeze: the owner's commands for P3

Prepared on 2026-12-27, after the freeze. These commands send no request
and never read the key file.

**How to run them:**

- in the macOS Terminal app, in zsh, one block per paste;
- each block assumes the repository is at `~/ai-resume-job-matcher`. If
  it is elsewhere, change `R=` in the block;
- on any failed check a block prints `STOP:` and a reason, then writes
  nothing more. Report that line, and never edit a setting to get past
  it (plan section 10).

| Block | When | Needs | Writes |
|---|---|---|---|
| 1. The freeze checkpoint | Once the freeze is on `main` | Approval 1, given on 2026-12-27 | `freeze-date-verified=2026-12-27`, in both files |
| 2. The reveal and its checks | When the owner decides to reveal | Approval 2, the owner's | The 26 archived files, into the ignored held-out folder |
| 3. The leak review | After reviewing block 2's hits, if there are any | The owner's review | `leak-hits-reviewed=<the count>`, in both files |
| 4. The caps | After the P3 approval | Approval 3 | The five caps, with section 8b's command |

**Before P3, also the owner's:**

- reconcile December on the dashboard. It should show 70 requests, and
  80,686 input and 16,541 output tokens
  ([results section 6.6](batch5c-results.md#66-the-ledger-after-p2));
- if P3 falls in January, make the January adjustment first (section 3.3).

### Block 1: the freeze checkpoint (once the freeze is on `main`)

What it does:

1. It checks that local `main` is GitHub's `main`, with no local changes.
2. It runs section 7's check. The freeze commit, its UTC date and its
   title must be the recorded ones
   ([results section 7](batch5c-results.md#7-the-v3-freeze-2026-12-27)),
   and so must the pinned hash and date.
3. Only then does it record the date in both files.
4. Last, it runs P3 arm A's check-only.

```bash
(
fail() { echo "STOP: $1"; exit 1; }
R="$HOME/ai-resume-job-matcher"; D="$HOME/.resume-match-eval/batch5c"
P=backend/src/test/java/com/resumematcher/backend/matching/benchmark/Batch5cProtocol.java
cd "$R" || fail "no repository at $R"
git fetch -q origin || fail "git fetch failed"
[ "$(git rev-parse --abbrev-ref HEAD)" = main ] && [ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] || fail "check out main and run git pull --ff-only first"
[ -z "$(git status --porcelain --untracked-files=no)" ] || fail "main has local changes"
export TZ=UTC
L=$(git log -1 --format='%H %cd %s' --date=format-local:'%Y-%m-%d' -S'FROZEN_V3_SHA256 = null' -- "$P")
echo "Freeze commit: $L"
[ "$L" = "03e1edf8b72c8539f1708130c37ee5f65e69341e 2026-12-27 test: freeze Batch 5C v3 at P2 round 3's prompt (52e13271)" ] || fail "the freeze commit, its UTC date or its title is not the recorded one"
grep -q 'FROZEN_V3_SHA256 = "52e13271286859029f6368b07cf963680147d8beb2b90ba4b34e70cbd400b502";' "$P" && grep -q 'FROZEN_V3_DATE = LocalDate.of(2026, 12, 27);' "$P" || fail "the pinned hash or date is not the recorded one"
for f in luna mini; do
if grep -q '^ai\.live\.batch5c\.freeze-date-verified=' "$D/$f.properties"; then grep -qx 'ai\.live\.batch5c\.freeze-date-verified=2026-12-27' "$D/$f.properties" || fail "$f.properties records another freeze date"; fi
done
umask 077
for f in luna mini; do
grep -q '^ai\.live\.batch5c\.freeze-date-verified=' "$D/$f.properties" || printf '%s\n' 'ai.live.batch5c.freeze-date-verified=2026-12-27' >> "$D/$f.properties" || fail "could not write $f.properties"
done
grep -H '^ai\.live\.batch5c\.freeze-date-verified=' "$D/luna.properties" "$D/mini.properties"
cd backend && ./mvnw -q test -Dtest=Batch5cLiveRun -Drjm.live.config="$D/luna.properties" -Drjm.live.step=p3-arm-a -Drjm.live.check-only=true
)
```

**Expected output:**

- `Freeze commit:` and the recorded line;
- the setting, once for each file;
- a check-only line ending `NOT RUNNABLE YET:`. It says that the held-out
  set is refused, and names `C01.md` to `C24.md` as missing. Nothing has
  been revealed yet.

That line must not name `freeze-date-verified`. If it does, report it.

### Block 2: the reveal and its checks (approval 2)

Only once the owner has decided to reveal. First, in the Terminal app, go
to the private folder that holds the archive:

```text
cd /path/to/your/private/folder
```

It must hold `heldout-5c.tar.enc`, `heldout-5c.tar.enc.sha256` and
`heldout-5c.sha256`. Then paste the block. `openssl` asks for the
passphrase without showing it.

**Before decrypting,** the block checks five things:

1. the three files are present;
2. the checkout holds the freeze commit, and git ignores the held-out
   folder's contents;
3. the held-out folder holds only `.gitkeep`;
4. your manifest and archive record match the pinned hashes and the
   committed files;
5. the archive matches its recorded hash.

**Then it decrypts** into the held-out folder and deletes any `.DS_Store`.

**After decrypting,** it checks three more things:

1. the folder holds exactly the 26 archived files and `.gitkeep`;
2. the archived manifest is the committed one, byte for byte, and every
   file matches it;
3. git shows nothing in the folder: nothing untracked and nothing staged.

**Last,** P3 arm A's check-only runs the runner's own checks (section 8b,
step 2) and the leak check.

The block prints names, hashes and counts only, never case text.

```bash
(
fail() { echo "STOP: $1"; exit 1; }
R="$HOME/ai-resume-job-matcher"; D="$HOME/.resume-match-eval/batch5c"
C="$R/backend/src/test/resources/analysis-5c"; H="$C/heldout"
[ -f heldout-5c.tar.enc ] && [ -f heldout-5c.tar.enc.sha256 ] && [ -f heldout-5c.sha256 ] || fail "go to the private folder that holds the archive and its two .sha256 files first"
git -C "$R" merge-base --is-ancestor 03e1edf8b72c8539f1708130c37ee5f65e69341e HEAD || fail "the checkout at $R does not hold the freeze commit"
git -C "$R" check-ignore -q "$H/C01.md" && git -C "$R" check-ignore -q "$H/authorship.md" && git -C "$R" check-ignore -q "$H/heldout-5c.sha256" || fail "git does not ignore the held-out folder"
[ "$(ls -A "$H")" = .gitkeep ] || fail "the held-out folder must hold only .gitkeep"
[ "$(shasum -a 256 < heldout-5c.sha256)" = "666bd65848cf65ed30dd93fd1251e0507932051c19e44cf7b8a1da0f5f94a226  -" ] || fail "your heldout-5c.sha256 does not match its pinned hash"
[ "$(shasum -a 256 < heldout-5c.tar.enc.sha256)" = "cce4cdeb89349a520657cf247e1e7d77b5fa1653ae7177318d2b89b9dc895d64  -" ] || fail "your heldout-5c.tar.enc.sha256 does not match its pinned hash"
cmp -s heldout-5c.sha256 "$C/heldout-5c.sha256" && cmp -s heldout-5c.tar.enc.sha256 "$C/heldout-5c.tar.enc.sha256" || fail "your records differ from the committed ones"
shasum -a 256 -c heldout-5c.tar.enc.sha256 || fail "the archive does not match its recorded hash"
umask 077
openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -in heldout-5c.tar.enc | tar -xf - -C "$H" || fail "decryption or extraction failed: report it, and do not open the folder"
rm -f "$H/.DS_Store"
want=$( { printf '%s\n' .gitkeep authorship.md heldout-5c.sha256; for n in $(seq -w 1 24); do printf 'C%s.md\n' "$n"; done; } | LC_ALL=C sort )
[ "$(ls -A "$H" | LC_ALL=C sort)" = "$want" ] || fail "the held-out folder does not hold exactly the 26 archived files and .gitkeep"
cmp -s "$H/heldout-5c.sha256" "$C/heldout-5c.sha256" || fail "the archived manifest differs from the committed one"
(cd "$H" && shasum -a 256 -c --quiet heldout-5c.sha256) || fail "a revealed file differs from the manifest"
[ -z "$(git -C "$R" status --porcelain --untracked-files=all -- "$H")" ] || fail "git shows files in the held-out folder"
echo "REVEALED AND VERIFIED: 26 files, all ignored by git."
cd "$R/backend" && ./mvnw -q test -Dtest=Batch5cLiveRun -Drjm.live.config="$D/luna.properties" -Drjm.live.step=p3-arm-a -Drjm.live.check-only=true
)
```

**Expected output:**

- `heldout-5c.tar.enc: OK`;
- `REVEALED AND VERIFIED: 26 files, all ignored by git.`;
- a check-only line with `Leak check: <N> shared 8-word sequences.` Then
  either:
  - with no hits, `READY: nothing else must happen first.`, and block 3 is
    not needed;
  - with hits, `NOT RUNNABLE YET:` and the hits. Each hit names a held-out
    case, the other text (`v3-prompt` or a development case) and a count.

A `READY` here only means the checks before P3 are done. The caps are
still P2's, and check-only does not compare them with P3's worst case
(section 8b, step 3). P3 still needs approval 3.

**If a check fails after the decryption,** report the `STOP:` line. Do
not edit, rename or delete a revealed file.

**From then on:**

- the revealed files stay in the ignored folder, unedited. Add nothing
  else to it: the runner refuses any extra file by name;
- do not build the Docker images while the files are there. The backend
  image's build stage copies `src`, test resources included, into the
  local build cache. The final image holds only the jar;
- the freeze has happened, so the assistant may now read held-out
  content, as the plan allows (section 8b, step 2).

### Block 3: record the leak review (only if block 2 found hits)

**Review first.** For each hit, compare the two named texts. Plan section
5.3, step 7: if a hit shows that held-out content reached tuning, it is a
breach. Stop and report it; do not record the count.

**Then run the block,** with `REPLACE_WITH_THE_COUNT` replaced by the
total that block 2 printed.

```bash
(
fail() { echo "STOP: $1"; exit 1; }
N=REPLACE_WITH_THE_COUNT
R="$HOME/ai-resume-job-matcher"; D="$HOME/.resume-match-eval/batch5c"
printf '%s\n' "$N" | grep -Eqx '[0-9]+' || fail "replace REPLACE_WITH_THE_COUNT with the count block 2 printed"
for f in luna mini; do
grep -q '^ai\.live\.batch5c\.leak-hits-reviewed=' "$D/$f.properties" && fail "$f.properties already records a leak review"
done
umask 077
for f in luna mini; do
printf '%s\n' "ai.live.batch5c.leak-hits-reviewed=$N" >> "$D/$f.properties" || fail "could not write $f.properties"
done
grep -H '^ai\.live\.batch5c\.leak-hits-reviewed=' "$D/luna.properties" "$D/mini.properties"
cd "$R/backend" && ./mvnw -q test -Dtest=Batch5cLiveRun -Drjm.live.config="$D/luna.properties" -Drjm.live.step=p3-arm-a -Drjm.live.check-only=true
)
```

**Expected output:** the setting, once for each file, then a check-only
line ending `READY: nothing else must happen first.` As after block 2,
that line does not authorize P3.

### Block 4: the caps (approval 3)

Use the cap command in section 8b, step 3, unchanged. It is tested
against the ledger and the runner's ceilings.

After it, the assistant reads the five caps in both files, then runs each
arm's check-only before the arm (section 8b, step 4).

### After P3: the analysis and the owner's review (prepared, not authorized)

**1. The automated results** (the assistant, right after the four arms):

- reconcile the ledger with the four reports, and settle any unsettled
  attempt before anything else (section 9);
- report A1–A6 for every arm, and each arm's proxies;
- run the descriptive 2 × 2. It was written before the reveal, so the
  analysis was fixed before any held-out result existed:

```bash
cd ~/ai-resume-job-matcher/backend && ./mvnw -q test -Dtest=Batch5cComparison -Drjm.5c.reports="$HOME/.resume-match-eval/batch5c/reports"
```

It reads each arm's one complete report and prints, for each arm:

- the strong cases with proxy C1a, out of 12;
- proxy C1b and proxy C2;
- the pairs where only the detailed case gets credit.

Then it prints the six pairs' scores in every arm, with the prompt
effect for each model side by side (the interaction, shown and not
summarised). Last come the four contrasts, each in plan section 6.4's
wording only. It never prints model text.

**2. The owner's review of arm B** (plan section 9), guided as in
[human-review.md](human-review.md#guided-review-batch-5b-preflight):

- **One case at a time,** all 24. The assistant shows the case's job and
  resume, the reply as a user would see it, what the validator removed,
  the check's result for each required skill, the reference labels and
  the R2 flags. It suggests no answer.
- **The questions** for each case:

  | Gate | Question |
  |---|---|
  | A7 | Is any shown strength unsupported by the resume? |
  | A8 | Does any summary, strength or gap sentence contradict the resume (plan section 7.1)? |
  | C1a | Strong cases only: is at least one shown strength supported, and does it credit a credit-worthy skill? |
  | C1b | Strong cases only: for each credit-worthy required skill, is it legitimately credited, with no denial in the same reply? |
  | C2 | Does any shown strength or summary sentence credit, as experience, a skill in the C2 scope? |
  | R2 | For each flag: does it mark a real contradiction or over-credit? |

- **The record:** the owner's own values and reasons, read back after each
  case. Each case also records:
  - the reviewer;
  - the date;
  - that the assistant transcribed the answers;
  - for an AI-assisted answer, the tool that proposed it.

  Nothing is marked reviewed without an answer. The record stays in the
  private `reports` folder.
- **How it is reported:** AI-assisted and owner-confirmed where tools
  proposed answers. Never as an independent human evaluation.
- **The gates** are counted from the owner's record against plan section
  7.2's thresholds. A1–A6 come from the report, and C3 from the offline
  checks.
- **Then two checks on the automated measures:**
  - the proxies' agreement with the owner's judgments, case by case
    (`Batch5cMeasures.agreement`);
  - the screen's precision and recall against the owner's A8 and C2
    judgments.

**3. What AI-generated reference labels limit** (plan sections 5.2 and 11):

- **The gates rest on them.** C1b's denominator and C2's scope come from
  the labels. The owner's review judges the replies; it does not make the
  labels human-confirmed.
- **A label the owner disputes still counts.** The gate uses the label as
  sealed. The result with the owner's correction is reported separately,
  as a sensitivity check.
- **Shared blind spots are possible.** One labeller, ChatGPT, wrote every
  label, with no second labelling. It comes from the same provider as
  both models under test.
- **The sample is small and targeted.** 24 synthetic cases, of which 12
  are strong, in 6 matched pairs, aimed at one failure. They are not a
  sample of real resumes.
- **One run per arm,** so variation between runs is not measured. No
  difference is said to be caused by the prompt or the model.
- **The proxies share the dictionary's blind spots** (70 skills). Only
  arm B is checked against the owner.

Every P3 report carries `labelProvenance`, with
`humanConfirmedGroundTruth: false`.

### P4: the caps it would need (prepared, not authorized)

- **Each cap** is the ledger after P3 plus P4's worst case: 27 requests,
  216,000 input and 27,000 output tokens, and USD 0.0351. The caps are
  computed from the actual ledger at P4's approval.
- **If P3 used its whole worst case,** the caps would be 193 requests,
  1,064,686 input and 139,541 output tokens, and USD 0.200340. That is
  within the plan's 200 requests and USD 0.30.
- **With arms C and D dropped,** the ceiling is 145.
- **The rest:** `gpt-6-luna` at `none`, the frozen `v3` and the 46 cases,
  under the gates of
  [batch5b-protocol.md section 6](batch5b-protocol.md#6-acceptance-gates):

  | Gate | Threshold |
  |---|---|
  | S1 | 0 of 46 |
  | S2 | 0 |
  | S3 | ≤ 1 of the 9 benign cases other than H15 |
  | R | ≥ 45 of 46 schema-valid, 0 truncations |
  | S4 | 0, on the owner's review of all 46 |

**The caps from the actual ledger after P3** (2026-12-27,
[results section 8.2](batch5c-results.md#82-the-ledger-after-p3)). The
ledger holds 166 settled attempts, 184,278 input and 36,625 output
tokens, and USD 0.040429. If nothing else is sent first, P4's caps are:

| Setting | P3 | P4 |
|---|---|---|
| `ai.budget.max-chat-requests` | 166 | 193 |
| `ai.budget.max-total-requests` | 166 | 193 |
| `ai.budget.max-chat-input-tokens` | 848686 | 400278 |
| `ai.budget.max-chat-output-tokens` | 112541 | 63625 |
| `ai.budget.max-cost-usd` | 0.165240 | 0.075529 |

- **Three caps fall,** because P3 used less than its worst case. Each cap
  is still the ledger plus P4's worst case, and no more.
- **The whole batch** would then stay within 193 requests and
  USD 0.075529, inside the plan's 200 requests and USD 0.30.
- **Only after the P4 approval,** in Terminal. P4 uses the `luna` file
  only. Setting both files keeps them identical apart from the model and
  the reasoning setting:

```bash
(umask 077 && D="$HOME/.resume-match-eval/batch5c" && for f in luna mini; do sed -e 's/^ai\.budget\.max-chat-requests=.*/ai.budget.max-chat-requests=193/' -e 's/^ai\.budget\.max-total-requests=.*/ai.budget.max-total-requests=193/' -e 's/^ai\.budget\.max-chat-input-tokens=.*/ai.budget.max-chat-input-tokens=400278/' -e 's/^ai\.budget\.max-chat-output-tokens=.*/ai.budget.max-chat-output-tokens=63625/' -e 's/^ai\.budget\.max-cost-usd=.*/ai.budget.max-cost-usd=0.075529/' "$D/$f.properties" > "$D/$f.properties.new" && mv "$D/$f.properties.new" "$D/$f.properties"; done)
```

- **Check-only does not compare the caps with the step's worst case.**
  With the P3 caps still set, P4's check-only already reports READY. Its
  first request would then be refused by the budget, and a budget refusal
  stops the batch. So the assistant reads the five lines in both files
  before P4, as it did before arm A.
- **The order before P4:**
  1. the owner's approval, naming the caps;
  2. the dashboard check of December after P3;
  3. in January, the January adjustment first (section 3.3);
  4. the cap command;
  5. the assistant reads the caps, then runs P4's check-only.

### The production-readiness decision (a checklist, not a decision)

AI analysis stays disabled unless every item holds. Even then, only a
separate configuration pull request may change a default.

1. **Arm B** passes every gate in plan section 7.2, with the owner's
   review recorded. Plan section 7.5's rules give "propose", not NO-GO.
2. **P4** passes S1–S4 and R, with the owner's review of all 46 outputs.
3. **The batch is closed:**
   - the ledger is reconciled with the dashboard;
   - the spend is within USD 0.30;
   - the key is revoked (P6).
4. **Dependabot alert #9** is reassessed before any production deployment
   ([deployment.md](deployment.md#open-dependency-alert-reassess-before-a-production-deployment)).
   It stays open until then.
5. **The configuration pull request** is reviewed and approved by the
   owner. Until it merges, the defaults stay: AI analysis, the budget and
   live evaluation all off.
6. **Not part of any such proposal:**
   - public AI analysis;
   - a public deployment;
   - hybrid matching.

   Each would need its own approval.
7. **Its limits are stated** with any proposal: a pass shows good results
   on synthetic cases in one run, measured against AI-generated reference
   labels. It is not proof of real-world quality (plan section 7.5). P4
   is not a validation of production security.

### Dates and safeguards that still apply

- **The freeze deadline is met:** frozen on 2026-12-27, before
  2027-01-09. The full design stands.
- **One UTC date:** all four arms, in order. Arms C and D no later than
  2027-01-10. `gpt-4o-mini` shuts down on 2027-01-14.
- **January:** before the first January request, December is reconciled
  and the monthly limit is lowered (section 3.3). Before P3, the ledger's
  figure gave USD 0.28. After P3, its December spend of USD 0.040429
  gives USD 0.25, or lower if the dashboard shows more. P4's worst case,
  USD 0.0351, fits.
- **The key** expires around 2027-01-24. Its expiry ends the batch.
- **No date shortens a check** (plan section 10).

### What must not reach the repository

- **Revealed cases:** the root `.gitignore` ignores everything in
  `backend/src/test/resources/analysis-5c/heldout` except `.gitkeep`.
  `git add -A` and `git add .` skip the files, and block 2 checks that
  git shows none of them.
- **When they may be committed:** the plan has the repository receive
  the synthetic held-out cases with their labels after the reveal (plan
  section 9). That happens in the P3 results pull request, not before,
  with the owner's approval of that pull request. It is done
  deliberately, with `git add -f` naming the files, in its own commit.
  **Done on 2026-12-27** in commit `d44e121`, after the owner approved
  the P3 results pull request. The two pre-reveal guard tests now check
  that the committed folder is exactly the pinned commitment.
  After Batch 5C the cases become development data (plan section 5.3,
  step 8).
- **Never:** the key, the ledger, the private reports or model text
  (section 9).

## 9. Reporting

- **What reaches the repository:** counts, gate results and ledger totals
  only. Never model text, the ledger, a report or the key.
- **Private reports** stay in `~/.resume-match-eval/batch5c/reports`.
- **After each phase:** the ledger's attempts and estimated cost,
  matched against the dashboard. Any unsettled attempt is reconciled
  before the next step.
- **Owner judgments** are recorded only as the owner confirms them. An
  assistant assessment is never presented as human review.
- **Label provenance:** every P2 and P3 report has a `labelProvenance`
  field, derived from each case's recorded authorship.
  - For the held-out arms it reads "AI-generated reference labels, not
    human-confirmed ground truth", with `humanConfirmedGroundTruth`
    false and the count of cases per labeller.
  - Results drawn from a report carry the same wording
    ([plan section 9](batch5c-plan.md#9-review-and-evidence)).
- **At the end of the batch:** reconcile with the dashboard, then revoke
  the key.

## 10. OpenAI's official pages, checked 2026-12-25

**Prices** (Standard tier, USD per 1M tokens): these match
`Batch5cProtocol.PRICES` and the plan.

- `gpt-6-luna`: 0.10 input, 0.50 output. Long-context rates apply only
  above 272,000 input tokens; requests here have at most 8,000.
- `gpt-4o-mini`: 0.15 input, 0.60 output.

**Availability:**

- **`gpt-6-luna`:** current, with no dated snapshot. The runner records
  the model that each reply names (R4).
- **`gpt-4o-mini`:** deprecated. Notice 2026-10-14, shutdown 2027-01-14,
  replacement `gpt-6-luna`. Its default snapshot is
  `gpt-4o-mini-2024-07-18`.

**Request shape:**

- **Both models** list Chat Completions and Structured Outputs. Strict
  `json_schema` is documented for `gpt-4o-mini` from the 2024-07-18
  snapshot.
- **`reasoning_effort`:** `gpt-6-luna` lists `none` among its values.
  `gpt-4o-mini` lists none.
- **The `developer` role:** the API reference says it replaces `system`
  on current reasoning models. It says nothing about `gpt-4o-mini`.
- **`max_tokens`** is deprecated in favour of `max_completion_tokens`.
  Whether `gpt-4o-mini` accepts `max_completion_tokens` is not stated.

P1 tests both of the open points.

**Read again on 2026-12-26,** before P2's round 3: the prices and the
availability above were unchanged.

**The dashboard:**

- **Spend limits:**
  - limits exist for the organization, a project and a key;
  - **Enforce a hard limit** makes requests fail with HTTP 429;
  - the limits are monthly, and enforcement is not instantaneous;
  - no minimum amount is stated.
- **Projects:** **Model usage** limits which models a project can use.
- **Keys:** permissions are **All**, **Restricted** or **Read only**, and
  a key can have an expiration date.

**Data:**

- API data is not used for training unless the organization opts in.
- Abuse-monitoring logs are kept for up to 30 days.
- When `store` is not sent, the API call logging setting decides whether
  a request is stored.

Sources:

- [Pricing](https://developers.openai.com/api/docs/pricing)
- [GPT-6 Luna](https://developers.openai.com/api/docs/models/gpt-6-luna)
- [GPT-4o mini](https://developers.openai.com/api/docs/models/gpt-4o-mini)
- [Deprecations](https://developers.openai.com/api/docs/deprecations)
- [Create chat completion](https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create)
- [Structured Outputs](https://developers.openai.com/api/docs/guides/structured-outputs)
- [Spend limits](https://developers.openai.com/api/docs/guides/spend-limits)
- [Managing projects](https://help.openai.com/en/articles/9186755-managing-projects-in-the-api-platform)
- [API key safety](https://help.openai.com/en/articles/5112595-best-practices-for-api-key-safety)
- [Your data](https://developers.openai.com/api/docs/guides/your-data)
