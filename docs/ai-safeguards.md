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

- The resume and the job description are placed inside `<resume>` and
  `<job_description>` tags. Any tag of that name inside a document is
  replaced with `[tag removed]`, so document text cannot close its own
  section.
- The system message says that text inside the tags is untrusted material to
  analyse, and that instructions inside it must never be followed.
- The model is given no tools. Its reply is parsed as data and validated; it
  is never executed or used to choose actions.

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
  - the content isn't a JSON object with exactly the expected arrays of at
    most 5 non-blank strings of at most 400 characters.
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

## Logging

- Provider failures are logged as a fixed diagnostic plus at most a status
  code or finish reason, under the request id.
- Never logged: request bodies, prompts, resume or job description text,
  provider responses, API keys, `Authorization` headers.
- Tests cover this: `ResumeAnalysisControllerIntegrationTest` (canary values
  absent from the log) and `ProviderClientSafeguardsTest` (no key or provider
  text in failure messages), plus E2E AI15, AI20 and AI23.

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
   file:

   ```properties
   ai.live-evaluation=true
   ai.budget.enabled=true
   ai.budget.ledger-path=${user.home}/.config/rjm-live/ledger.json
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
   embedding.api.dimensions=1536
   chat.api.max-input-tokens=6000
   ```

4. **Tell the person running the evaluation, in chat:**
   - the key file's path (never its contents);
   - that the provider-side safeguards from step 1 are in place;
   - the date the prices were checked.

5. **Only then may a live run start.** It reads the key from that file,
   never prints it, sends only synthetic documents, and stops as soon as the
   guard refuses.

