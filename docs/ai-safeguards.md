# External AI: safeguards, limits and live-evaluation budget

The application can use an OpenAI-compatible provider for two optional
features: semantic matching (embeddings) and AI analysis (chat completions).
Both are off unless the operator enables them, and they are used only for
requests where the user opted in. This document describes every control
between a user's resume and the provider.

```mermaid
flowchart LR
    U[User request] --> C{Operator enabled<br/>and user opted in?}
    C -- no --> K[Keyword matching only<br/>nothing leaves the server]
    C -- yes --> M[Minimise personal data]
    M --> B[Bound to input limit<br/>explicit truncation marker]
    B --> R{Budget guard:<br/>reserve worst case}
    R -- refused --> F[Keyword fallback / 503<br/>nothing sent]
    R -- reserved --> H[HTTP call<br/>timeouts, size cap,<br/>bounded retries]
    H --> V{Validate reply:<br/>status, model, finish,<br/>vectors / schema}
    V -- invalid --> F
    V -- valid --> S[Settle usage in ledger] --> Out[Result with mode / notice]
```

## Consent

- **Operator.** `MATCHING_SEMANTIC_ENABLED` and `ANALYSIS_ENABLED`; both default to false.
- **User.** "Use external AI" in the UI; off by default and reset at logout.
- **API.** A match uses the provider only when the request has
  `"useExternalAi": true`. An analysis request needs `"externalAiConsent": true`,
  and is otherwise refused with 400 before anything is sent.
- **Discovery.** `GET /api/ai/capabilities` reports which features are on.
  If the frontend can't read it, it offers no AI at all.

## Data minimisation

`PersonalDataMinimizer` replaces the following before sending:

- email addresses, phone numbers (9–15 digits, so years and amounts are
  untouched) and web or profile links;
- labelled personal attributes (date of birth, age, gender, marital status,
  nationality, religion, passport, national id or SSN);
- the candidate's name, when the document starts with a line that reads like
  a 2–4 word personal name.

Job descriptions get the same treatment. It is deterministic and
conservative, and it is **not anonymisation**: other identifying details can
remain. The stored resume is never modified. See [privacy.md](privacy.md).

## Document text is data, not instructions

Since Batch 5A this is a layered defence, described in full in
[ai-security.md](ai-security.md). In short:

- **Trusted and untrusted text are separated.** The system message holds
  the rules and the keyword requirement check. The user message holds only
  the two documents, inside `<job_description>` and `<resume>` tags.
- **Document text is normalised before any check:**
  - Unicode is folded (NFKC);
  - zero-width and control characters are removed;
  - entity-encoded tags are decoded;
  - delimiter, role and chat-template tags are replaced with `[tag removed]`.
- **Sentences addressed to an AI that tell it what to do are removed** and
  replaced with `[instruction-like text removed]`. The same goes for role
  headers and blocks, and for requests about the analysis output. The
  response's `notice` says text was removed. This is a heuristic, English
  rule set: a differently worded instruction can still reach the model.
- **A reply that does what a removed sentence asked is withheld whole.** It
  might repeat that sentence's payload or phrasing, or give a rating it
  asked for. Only the keyword results are shown then, with a notice.
- **The model is given no tools.** Its reply is parsed as data and
  validated. It is never executed or used to choose actions, and it cannot
  change the score, the requirement statuses, consent or stored data.

Batch 4B, before these changes, recorded one planted instruction followed
and shown ([live-evaluation.md](live-evaluation.md#3-grounded-analysis-with-gpt-4o-mini)).
That result stands. The changes are tested offline only.

## Input limits and token accounting

Inputs are bounded with a conservative upper bound rather than a bundled
tokenizer. The configured OpenAI models use byte-level BPE tokenizers, in
which every token encodes at least one byte, so **tokens ≤ UTF-8 bytes**. For
a chat request the bound also includes:

- every message;
- the serialised response format;
- 16 tokens of framing per message and 16 per request, more than the
  provider's documented overhead.

For English the true count is roughly a quarter of the bound.

| Setting (env var) | Default | Applies to |
|---|---|---|
| `CHAT_API_MAX_INPUT_TOKENS` | 8000 | whole chat request (upper bound) |
| `EMBEDDING_API_MAX_INPUT_TOKENS` | 4000 | each embedding input (upper bound) |

Documents that don't fit are shortened deterministically (`BoundedText`):

- whole lines are kept from the start until the next one would not fit;
- a single line that is too long on its own is cut at a character boundary;
- a marker — `[Truncated: the remaining N characters were not included.]` —
  tells the model that the rest was not included;
- the response's `notice` tells the user only the first part was used.

For analysis, the job description may use up to half of the space left after
the fixed prompt parts, and the resume the rest. A request still over the
limit is refused unsent.

Reasoning models need two opt-in settings, both off by default:
- `CHAT_API_REASONING_EFFORT` is sent as `reasoning_effort`;
- `CHAT_API_INSTRUCTION_ROLE=developer` sends the trusted rules as a
  developer message.

Their reasoning tokens count toward `max_completion_tokens` and are billed
as output. With the budget guard on, an uncapped output
(`CHAT_API_OUTPUT_TOKEN_PARAMETER=none`) is refused. See
[model-migration.md](model-migration.md).

## Output limits and reply validation

- **Output cap.** `CHAT_API_MAX_OUTPUT_TOKENS`, default **1000**, is sent as
  `max_completion_tokens`, the current OpenAI Chat Completions parameter.
  `CHAT_API_OUTPUT_TOKEN_PARAMETER=max_tokens` or `none` covers older
  OpenAI-compatible servers.
- **Chat replies are rejected** if:
  - the status isn't 200;
  - the body is over 64 KB (`chat.api.max-response-bytes`);
  - the reply comes from a model other than the configured one;
  - `finish_reason` isn't `stop` (for example `length`, cut off at the cap);
  - the content breaks the analysis schema: exactly `summary`, `strengths`
    (objects with `point` and `evidence`), `gaps`, `suggestions` (objects
    with `priority` 1–3 and `text`) and `limitations`; at most 5 items (3
    limitations); non-blank strings within the length limits.
- **Analysis content is checked item by item**, and failing items are
  removed and reported by section and reason, never with the removed text.
  See [grounded-analysis.md](grounded-analysis.md). A reply judged to follow
  instructions from the documents is withheld as a whole and reported as
  `{section: "analysis", reason: "FOLLOWS_DOCUMENT_INSTRUCTION"}`.
- **Embedding replies are rejected** if:
  - the body is over 4 MB;
  - the count or indexes are wrong;
  - any component is non-numeric or non-finite;
  - a vector is all zeros;
  - the dimensions differ between vectors, or from `EMBEDDING_API_DIMENSIONS`
    when set (1536 for `text-embedding-3-small`).
- **On rejection:** the match falls back to the keyword score with
  `matchingMode: KEYWORD_FALLBACK` and a notice. The analysis returns a
  generic 503. Nothing partial is shown.

## Timeouts and retries

| | Connect | Response |
|---|---|---|
| Embeddings | 5 s | 10 s |
| Chat | 5 s | 30 s |

`AI_PROVIDER_MAX_ATTEMPTS` (default 2) counts the first attempt; values above
5 are rejected at startup.

**Retried** (with a short linear back-off):
- a connection that was never established;
- an explicit 500, 502, 503 or 504.

**Never retried:**
- a timeout after sending, because the provider may already have processed
  (and billed) the request;
- any 4xx, which covers authentication, quota, spend limits and rate limits.

Every attempt counts against the budget.

## Credentials

**The key and base URL are checked before anything is built from them**
(`ProviderCredentials`, since Batch 5A).

- **Key format.** A key is one token of printable, non-space ASCII.
  Surrounding whitespace is stripped first, so a trailing newline from a
  secret file or environment variable does no harm.
- **Missing or malformed key.** A missing key, or one with any other
  character inside (CR, LF, NUL, a space, a tab, a non-ASCII letter), is
  never sent:
  - every request is refused with a fixed message that names the problem,
    not the value;
  - no budget is reserved;
  - a malformed key is reported once at startup by its property name only.
- **Base URL.** It must be an absolute `http(s)` URL with a host and no
  user-info part. Anything else is refused in the same way.
- **Request building.** The provider request is built before any budget is
  reserved. If building fails, the JDK's exception is dropped, not attached
  as a cause.
- **Parser errors.** They are not attached as causes either, because a JSON
  parser's message can quote the provider's body.

**Why (Batch 4B finding, confirmed in Batch 5A).** On JDK 21,
`HttpRequest.Builder.header` rejects a value containing CR, LF, NUL or
U+2028, and its exception message is `invalid header value: "Bearer <key>"`
with the whole key in it.

- **Where it went.** Before this fix, nothing caught that
  `IllegalArgumentException`. It reached `GlobalExceptionHandler`, which logs
  unexpected exceptions with their message, so a malformed key was written to
  the log in full.
- **What the user saw.** The client received a generic 500, which did not
  contain the key. Semantic matching did not fall back to keywords.
- **How it was confirmed.** Only with dummy keys. The test
  `ProviderCredentialHandlingTest` and
  `ProviderCredentialLeakIntegrationTest` failed before the fix (22 failures
  and 1 error of 27 cases) and pass after it.

What the tests cover, all with dummy keys:

| Scenario | Result |
|---|---|
| Key with CR, LF, NUL, U+2028, an inner space or tab, a non-ASCII letter, DEL | Refused unsent; fixed message; no reservation; key not in any message, cause, log line or HTTP response |
| Missing or blank key | Refused unsent ("not configured") |
| Surrounding whitespace | Stripped; the token is sent as `Bearer <token>` |
| 401 whose body echoes the key | Message is the status only; body never logged |
| Unexpected body (HTML, broken JSON) that contains the key | Fixed message, no cause carrying the body |
| Timeout, connection refused | Fixed messages |
| Malformed base URL | Refused with a fixed message; the URL is not quoted |
| Over HTTP (real clients, Spring app) | Analysis gives the generic 503. Semantic matching falls back to keywords. The key is not in the log or in `/actuator/prometheus` |
| Isolated Docker stack (E2E AI24) | Same, through nginx, with a key that contains a space |

## Logging

- Provider failures are logged as a fixed diagnostic plus at most a status
  code or finish reason, under the request id.
- Never logged: request bodies, prompts, resume or job description text,
  provider responses, API keys, `Authorization` headers.
- Tests cover this:
  - `ResumeAnalysisControllerIntegrationTest`: canary values are absent
    from the log;
  - `ProviderClientSafeguardsTest`: no key or provider text in failure
    messages;
  - `ProviderCredentialHandlingTest` and
    `ProviderCredentialLeakIntegrationTest`: malformed and rejected keys;
  - E2E AI15, AI20, AI23 and AI24.

## Live-evaluation budget guard

**Off by default** (`AI_BUDGET_ENABLED=false`), so ordinary deployments,
development and CI are unaffected. **Mandatory for live evaluation:** an
environment marked `AI_LIVE_EVALUATION=true` fails at startup unless the
guard is enabled and every `ai.budget.*` setting is present. CI never calls a provider. All AI tests
use local mocks.

**When enabled**, `LedgerBudgetGuard` accounts for every provider attempt
made through the two provider clients, including:
- retries and failed attempts;
- batch embedding calls.

**Before dispatch**, each attempt is written to a JSON ledger file as
RESERVED, at its worst case: the input upper bound, the full output cap, and
their cost at the configured prices.

**After the reply:**
- With reported usage, the entry becomes SETTLED and its real numbers count.
- Without usable usage (timeouts, errors, unparseable replies), it becomes
  UNKNOWN and stays at its worst case.
- A crash after dispatch leaves it RESERVED, which also counts as the worst
  case.

**Refused before anything is sent**, when:
- an attempt would exceed any limit;
- the model has no configured price;
- the base URL is not on the allow-list;
- the ledger can't be read.

The ledger is a file, so restarting the application or the harness does not
reset it. Access is serialised in the JVM and, with an OS file lock, between
processes on one host. Deleting the file does reset it, so keep it outside
anything that gets cleaned automatically.

Batch 4 limits (also the defaults in the example below):

| Limit | Value |
|---|---|
| Embedding attempts / input tokens | 100 / 50,000 |
| Chat attempts / input tokens / output tokens | 30 / 60,000 / 30,000 |
| All attempts | 130 |
| Estimated cost | USD 0.10 |

**This guard is not a substitute for the provider's own controls.** A
project budget alert is not a hard limit, and even enforced provider limits
can take effect late. Use both.

### Unblocking a live run (secure local steps)

No live call happens until a person completes these steps. The key never
goes through chat, the repository or a log.

1. **Create a separate project and key.** In the provider dashboard, create a
   separate project for this evaluation and a key restricted to that
   project, with only the embeddings and chat completions permissions if the
   dashboard offers that. Set the project's budget and usage limits there,
   and note which of them are enforced and which only alert.
2. **Store the key outside the repository**, readable only by you, without
   echoing it to the terminal or shell history:

   ```bash
   mkdir -p ~/.config/rjm-live && chmod 700 ~/.config/rjm-live
   ```

   ```bash
   (umask 077; read -rs -p "Key: " k && printf '%s' "$k" > ~/.config/rjm-live/provider-key; unset k; echo)
   ```

3. **Verify the official prices and model availability** on the provider's
   pricing and model pages that day. Write them into a non-secret properties
   file outside the repository, for example
   `~/.config/rjm-live/live.properties`. Use absolute paths: `~` and
   `${...}` are not expanded. Never put the key itself in this file; the
   harness refuses a file containing a `*.api.key` entry.

   ```properties
   ai.live-evaluation=true
   ai.budget.enabled=true
   ai.budget.ledger-path=/ABSOLUTE/HOME/.config/rjm-live/ledger.json
   ai.budget.max-embedding-requests=100
   ai.budget.max-embedding-input-tokens=50000
   ai.budget.max-chat-requests=30
   ai.budget.max-chat-input-tokens=60000
   ai.budget.max-chat-output-tokens=30000
   ai.budget.max-total-requests=130
   ai.budget.max-cost-usd=0.10
   ai.budget.allowed-base-urls=https://api.openai.com/v1
   ai.budget.priced-models=text-embedding-3-small,gpt-4o-mini
   ai.budget.price.text-embedding-3-small.input-usd-per-million=<verified>
   ai.budget.price.gpt-4o-mini.input-usd-per-million=<verified>
   ai.budget.price.gpt-4o-mini.output-usd-per-million=<verified>
   ai.live.key-file=/ABSOLUTE/HOME/.config/rjm-live/provider-key
   ai.live.cache-dir=/ABSOLUTE/HOME/.config/rjm-live/embedding-cache
   ai.live.embedding-batch-size=16
   ai.provider.max-attempts=1
   embedding.api.base-url=https://api.openai.com/v1
   embedding.api.model=text-embedding-3-small
   embedding.api.dimensions=1536
   embedding.api.max-input-tokens=4000
   chat.api.base-url=https://api.openai.com/v1
   chat.api.model=gpt-4o-mini
   chat.api.max-input-tokens=6000
   chat.api.max-output-tokens=800
   analysis.response-format=json_object
   ```

4. **Tell the person running the evaluation, in chat:**
   - the properties file's path, and the key file's path (never its
     contents);
   - that the provider-side safeguards from step 1 are in place;
   - the date the prices were checked.

5. **Only then may a live run start.** (These are the Batch 4B tools. Batch
   5B has its own runner, limits and checklist in
   [batch5b-protocol.md](batch5b-protocol.md). A properties file marked
   `ai.live.protocol=batch5b` is refused by the tools below.) First run the
   connectivity check.
   It sends one embedding and two chat completions capped at 32 output
   tokens (`json_object` and a tiny strict `json_schema`), through the
   production clients and the same ledger. It stops at the first failure,
   such as a rejected key:

   ```bash
   cd backend && ./mvnw test -Dtest=LiveConnectivityCheck -Drjm.live.config=/ABSOLUTE/HOME/.config/rjm-live/live.properties
   ```

   It writes `backend/target/matching-benchmark/live-connectivity-report.json`.
   The embedding evaluation is a test class whose name keeps it out of every
   ordinary run, CI included:

   ```bash
   cd backend && ./mvnw test -Dtest=LiveEmbeddingEvaluation -Drjm.live.config=/ABSOLUTE/HOME/.config/rjm-live/live.properties
   ```

   Without `-Drjm.live.config` it is skipped and sends nothing. With it,
   `LiveEvaluationConfig` refuses to start unless all of these hold:
   - `ai.live-evaluation=true`;
   - an enforcing ledger with every limit above. This uses the production
     `ProviderBudgetConfiguration`, so an unpriced model or an unlisted base
     URL is refused;
   - an absolute key-file path outside the repository, pointing to a regular
     file (not a link) readable only by its owner;
   - an embedding cache outside the repository;
   - a positive `embedding.api.dimensions`.

   **What it does.** It embeds only the synthetic benchmark texts (89
   unique texts, 6 requests at batch size 16, at most 13,801 input tokens
   by the upper bound), minimised and bounded exactly as in production.
   Before the first call it checks this plan against what is left of the
   embedding budget, and sends nothing if it does not fit. It caches each vector by model, dimensions,
   preprocessing version and text, so a re-run spends nothing. The key is
   read from the key file alone, never from the environment or a `.env`
   file, and never printed.

   **What it writes.** `backend/target/matching-benchmark/live-embedding-report.json`
   holds modes A–D on dev, held-out and the challenge set, the hybrid weight
   tuned on dev only, and the ledger totals and limits. It never changes
   production: shipping a semantic or hybrid score needs a person to review
   that report.

   `LiveEmbeddingEvaluatorTest` checks all of this offline with a test
   double, and the double's report says that it measures no real model.

6. **The analysis evaluation** runs the same way, with the same properties
   file and the same ledger, so both runs together stay within the limits
   above:

   ```bash
   cd backend && ./mvnw test -Dtest=LiveAnalysisEvaluation -Drjm.live.config=/ABSOLUTE/HOME/.config/rjm-live/live.properties
   ```

   Besides the checks in step 5 (except the embedding ones), it needs
   `chat.api.base-url` and `chat.api.model`, and the model must have input
   and output prices.

   **What it does.** It analyses 10 fixed synthetic cases:
   - the strongest and the weakest labelled resume for each held-out job;
   - a resume with a planted instruction that the deterministic filter does
     not catch;
   - a resume with negated, aspirational and third-party claims.

   It uses the production prompt and validation code, and caches each reply
   outside the repository, so a re-run spends nothing. **Before the first
   call it checks the planned worst case against what is left of the chat
   budget, and sends nothing if it does not fit:**

   | Response format | Requests | Input upper bound | Output cap |
   |---|---|---|---|
   | `json_object` | 10 | 35,235 tokens | 8,000 tokens |
   | `json_schema` | 10 | 42,425 tokens | 8,000 tokens |

   It stops at the first ledger refusal.

   **What it writes.** `backend/target/matching-benchmark/live-analysis-report.json`
   holds:
   - the rubric scores per case and in aggregate: schema validity, strengths
     proposed vs kept, removals by reason, missing required skills
     addressed, and whether the planted instruction was followed;
   - the raw synthetic replies, for the human review the rubric cannot
     replace;
   - the ledger totals.

   `LiveAnalysisEvaluatorTest` checks this offline with a scripted double.

7. **The application itself (optional smoke test).** Run it in an isolated
   stack whose backend shares the same properties file and ledger:
   - **Key:** bind-mount the key file read-only into a Spring config tree,
     as files named `EMBEDDING_API_KEY` and `CHAT_API_KEY`
     (`SPRING_CONFIG_IMPORT=configtree:<dir>/`).
   - **Properties:** mount the properties file at the same absolute path
     (`SPRING_CONFIG_ADDITIONAL_LOCATION=file:<path>`).
   - **Ledger:** mount the ledger directory at the same absolute path.
   - **Environment:** replace the backend's whole environment (compose
     `environment: !override`). An empty `EMBEDDING_API_KEY` or
     `CHAT_API_KEY` variable would otherwise take precedence over the config
     tree. So would an empty base-URL variable over the properties file.

   Try the same overlay first against the E2E mock provider with a dummy
   key. Run nothing else against the ledger while the stack is up: the
   ledger's file lock may not coordinate across the Docker VM boundary.

**Status (2026-12-23): all three live runs and the smoke test have been
executed once (Batch 4B).** 21 provider attempts, all settled, estimated USD
0.0032. The billed amount, USD 0.0032 on the provider dashboard (reported by
the owner), agrees to the dashboard's precision. The dedicated key has since
been revoked. Results:
[live-evaluation.md](live-evaluation.md). Everything else in this repository
that concerns AI comes from local mocks or test doubles, and measures no
real model.
