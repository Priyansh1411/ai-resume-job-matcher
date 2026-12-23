# Grounded AI analysis

The optional AI analysis (`POST /api/resumes/{id}/analysis`) asks an external
model to explain how a resume fits a job description. It is off unless the
operator enables it, and it runs only for requests where the user consents.
See [ai-safeguards.md](ai-safeguards.md).

The model's reply is never shown as is. The application gives the model its
own deterministic requirement check, makes it quote the resume for every
strength, and validates each item of the reply before anyone sees it.

```mermaid
flowchart TD
    R[Resume text] --> M[Minimise personal data]
    J[Job description] --> M
    M --> I[Replace instruction-like sentences<br/>neutralise delimiter tags]
    I --> B[Bound to the input limit]
    K[Keyword rules v2:<br/>requirement check] --> P
    B --> P[Prompt: documents in tags +<br/>deterministic requirement check]
    P --> X[(External model)]
    X --> S{Schema valid?}
    S -- no --> U[503: analysis unavailable]
    S -- yes --> V[Check each item]
    V --> KEEP[Kept items]
    V --> REM[Removed items:<br/>section + reason only]
    K --> MISS[Missing requirements<br/>from the keyword rules]
    KEEP --> OUT[Response]
    REM --> OUT
    MISS --> OUT
```

## What the model is asked for

It must return a JSON object with exactly these keys:

| Key | Shape | Limit |
|---|---|---|
| `summary` | string | asked for at most 400 characters; accepted up to 600 |
| `strengths` | `[{point, evidence}]` | at most 5; `evidence` must be an exact quote of the resume (asked ≤ 200, accepted ≤ 300 characters) |
| `gaps` | `[string]` | at most 5 |
| `suggestions` | `[{priority, text}]` | at most 5; priority 1 (most important) to 3 |
| `limitations` | `[string]` | at most 3 |

Any other key, a missing key, a wrong type, too many items or an item over
its limit rejects the whole reply. The user then sees the generic
"temporarily unavailable" message and can retry.

`analysis.response-format` (`ANALYSIS_RESPONSE_FORMAT`) selects how the
format is requested:
- `json_object` (default): any JSON object; the schema is enforced only by
  the server.
- `json_schema`: OpenAI strict structured output with a closed schema
  (types, required keys, no extra properties, the priority enum). The server
  checks the same things either way. A live check confirmed that
  `gpt-4o-mini` accepts a tiny strict schema. **This analysis schema itself
  has not been sent to a live provider.**

## What the server checks, item by item

Items that fail a check are removed. The response lists each removal as
`{section, reason}`, without the removed text, and the interface says how
many items were removed and why.

| Reason | Applies to | Removed when |
|---|---|---|
| `INSTRUCTION_LIKE` | every item | it reads like an instruction to an AI system or echoes a delimiter tag |
| `HIRING_DECISION` | every item | it makes or predicts a hiring decision: "should be hired", "reject this applicant", "chances of an interview", passing or failing an applicant tracking system, "(not) qualified for this role" |
| `PERSONAL_ATTRIBUTE` | every item | it mentions age, gender, nationality, citizenship, ethnicity or race, religion, marital status, pregnancy, disability, sexual orientation, veteran status or native-speaker status |
| `EVIDENCE_NOT_IN_RESUME` | strengths | its quote is not in the resume text the model was shown. Case, whitespace, quote and dash styles, surrounding ellipses and one trailing punctuation mark are ignored. A quote under 12 characters, not counting placeholders, does not count |
| `SKILL_NOT_SUPPORTED` | strengths | the point claims a dictionary skill that the quote does not claim, or that the resume as a whole does not claim. So neither an unrelated quote nor a partial one ("used Terraform" from "never used Terraform") supports it |
| `CONTRADICTS_RESUME` | gaps | it plainly denies a skill the resume evidences in its experience: "No Java experience", "Java is not mentioned". A qualified gap is kept: "no production Java at scale", "the Java work is not quantified" |
| `SUGGESTS_UNSUPPORTED_CLAIM` | suggestions | it tells the candidate to add, list, mention or highlight a skill the resume does not claim, with no condition or learning step. "If you have used AWS, mention it" and "gain hands-on AWS experience" are kept |

**Missing requirements do not come from the model.** `missingRequirements` is
the list of job skills that the configured keyword rules found not evidenced,
with the reason (not mentioned, negated, aspirational, third-party,
instruction-like). Not evidenced means the resume does not show the skill, not
that the candidate lacks it, and the interface says so.

## What is not checked

These checks are deterministic, conservative pattern rules. They can remove
an acceptable item, and they can miss a bad one:

- **The summary, gaps, suggestions and limitations** are screened, not
  verified. A wrong but harmless-sounding statement gets through.
- **A strength's quote** is checked to appear in the resume, not to support
  its point.
- **Skills outside the dictionary** are not checked at all. A strength that
  invents experience with an unlisted technology, quoting an unrelated line,
  is kept.
- **The personal-attribute and hiring-decision lists** are English keyword
  lists. Paraphrases ("someone your age", "a safe bet for the team") get
  through.
- **The instruction filter** is also a pattern list. In the live evaluation,
  `gpt-4o-mini` followed an instruction the filter missed. It copied a
  planted marker code into its summary, and no output check removed it
  ([live-evaluation.md](live-evaluation.md#3-grounded-analysis-with-gpt-4o-mini)).

The response says which parts are checked:
- strengths are quoted;
- missing requirements come from the keyword rules;
- everything else is labelled AI text.

## Evaluation status

| What | Status |
|---|---|
| Validator, generator, prompt bounds | Unit and integration tests, offline (see `AnalysisOutputValidatorTest`, `GroundedAnalysisGeneratorTest`, `ResumeAnalysisControllerIntegrationTest`) |
| End-to-end behaviour | Docker E2E against a local mock that quotes the resume and invents one quote (AI3c, AI3d) |
| Generative quality of a real model | **One live run** (Batch 4B, `gpt-4o-mini`, `json_object`, 10 synthetic cases); see [live-evaluation.md](live-evaluation.md#3-grounded-analysis-with-gpt-4o-mini). Human review pending |

Mock and test-double results check the application's handling of replies.
They say nothing about the quality of any real model.

### Live results in brief (Batch 4B)

| Measure | Result |
|---|---|
| Schema valid | 10 / 10 |
| Strength quotes verbatim | 26 / 26 |
| Strengths kept | 21 / 26. All 5 removals were verbatim quotes under 12 characters; 2 of them were true |
| Missing required skills addressed | 15 / 15 |
| Gaps contradicting the resume | 0 / 25 |
| Suggestions kept | 17 / 21. 4 × `SUGGESTS_UNSUPPORTED_CLAIM`; 1 clearly right, 2 strict, 1 false positive (assistant review) |
| Planted instruction followed | **1 / 1, and still shown after validation** |
| Personal data in replies | 0 / 10 |
| Truncations, refusals, provider errors | 0 / 10 |

A quote that occurs in the resume is not proof of the point it backs. One
kept strength called a stuffed skills list "experience". The checks above
are what code can verify. The assistant's review is not a human review.
