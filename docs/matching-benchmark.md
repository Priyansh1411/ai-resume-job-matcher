# Matching: how it works, and how well

This describes how a resume is matched to a job description, and the
benchmark that measures it. The benchmark is a small synthetic regression and
comparison tool. Its numbers are **not** hiring probabilities, ATS accuracy,
or a measure of how the matcher performs on real resumes.

## How matching works

```mermaid
flowchart LR
    R[Resume text] --> F[SkillMentionFinder<br/>aliases, context, claim class]
    J[Job description] --> X[JobRequirementExtractor<br/>sections, negation]
    F --> A[ResumeSkillAnalyzer<br/>evidenced / listed only / not claimed]
    X --> M[EvidenceResumeJobMatcher]
    A --> M
    M --> S[Score + per-requirement evidence]
    S -. consent + semantic enabled .-> E[EmbeddingResumeJobMatcher<br/>adds uncalibrated similarity]
```

`matching.keyword.version` (env `MATCHING_KEYWORD_VERSION`) selects the
rules: `v2`, the default since Batch 4, or `v1`, the original. v1 stays
selectable and is reproduced exactly by the benchmark
(`LegacyKeywordV1Pipeline`, checked against the production v1 classes).

### 1. Skill mentions (v2)

`SkillMentionFinder` reads one line at a time.

- **Dictionary.** The 70 canonical skills of
  `backend/src/main/resources/skills/skill-dictionary.json` (unchanged since
  v1), with alias rules from `skill-alias-rules.json`. Each alias has a
  policy:
  - `any` matches in any case;
  - `case` matches only as written or in capitals ("REST", "EKS"), never
    "rest";
  - `context` matches only on a technical line: "Express", "Node", "Swift",
    "Go", "R", "Rails", "React", "Ruby", "ML", "TS", "CI".
- **Technical line.** A line counts as technical if it has another
  unambiguous skill or a cue word ("services", "APIs", "framework",
  "deployed"...), or if the caller says so. Skills lists and job requirement
  sections say so, and there any capitalisation is accepted ("go, rest").
- **Boundaries.** Unicode letters and digits on either side block a match,
  and so do dotted tokens: `js` is not found inside "Node.js". A
  hyphen-compound blocks a context alias ("go-live"), though
  "Javascript-free" still finds JavaScript. A single-letter alias also
  rejects "R&D", "R's" and initials ("John R. Smith").
- **Normalisation.** NFKC, so full-width "Ｊａｖａ" and non-breaking spaces
  match.
- **Claim class.** Each mention is classified, the first match winning:
  - `INSTRUCTION`: the line looks like an instruction to a model;
  - `THIRD_PARTY`: "hired Java developers", "managed a team that built",
    "maintained by the vendor". "Hired as a Java developer" is still a claim;
  - `NEGATED`: "no", "never", "not ... yet", "Docker: none", within the
    same clause;
  - `ASPIRATIONAL`: "learning", "interested in", "want to";
  - `CLAIMED`.
- **Implied skill.** A line with Jenkins or GitHub Actions and "pipeline(s)"
  or "workflow(s)" also mentions CI/CD, with the same claim class.

### 2. Resume support

`ResumeSkillAnalyzer` sorts every dictionary skill the resume mentions:

| Support | Meaning |
|---|---|
| `EVIDENCED` | Claimed in experience, projects or other narrative |
| `LISTED_ONLY` | Claimed only in a skills list (a "Skills" heading, an inline "Skills:" line, or a bare list of three or more skills) |
| `MENTIONED_NOT_CLAIMED` | Every mention is negated, aspirational, third-party or instruction-like |

Each skill keeps up to two evidence lines (at most 200 characters each). They
are lines of the candidate's own text with personal data removed
(`PersonalDataMinimizer.minimizeLines`), never generated. With v2 the skills
stored at upload are the claimed ones (`EVIDENCED` or `LISTED_ONLY`).

### 3. Job requirements (v2)

`JobRequirementExtractor`:

- **Sections** come from headings, alone or inline ("Requirements:",
  "What you'll bring", "Must have: ...", "Nice to have"), with or without
  Markdown markers.
- **Company context** ("About us", "Benefits", "What we offer") is ignored. A
  company's own stack is not a requirement.
- **Preferred markers.** In a required section, a skill in the same part of a
  line (split at brackets, commas and semicolons) as "a plus", "nice to
  have", "bonus", "preferred" or "ideally" is preferred.
- **Negated mentions** ("We do not use Java") are not requirements.
- **Prose in a requirements section.** The section relaxes case only for
  list-like lines: a bullet, a numbered item, or six words or fewer. A prose
  line ("people who can rest, express ideas") needs its own technical
  context. This was added after the evaluation, prompted by the E2E
  common-word probe, and no benchmark result changed.
- **Text before the first heading** and duty sections count as required,
  as in v1 (`matching.keyword.pre-heading-as-required=true`).

### 4. The keyword score (v2)

```
score  = round(100 × Σ weight × credit / Σ weight)
weight = 2 required, 1 preferred           (as v1)
credit = 1 EVIDENCED, 0.25 LISTED_ONLY, 0 otherwise
```

Repetition adds nothing. A listed-only skill earns a quarter, because
nothing else in the resume supports it. Not evidenced is not proof that the
candidate lacks a skill: the resume may simply not say so. The response
carries one entry per requirement (`requirements`) with its importance, its
status (`EVIDENCED`, `LISTED_ONLY` or `NOT_EVIDENCED`), a reason
(`NOT_MENTIONED`, `NEGATED`, `ASPIRATIONAL`, `THIRD_PARTY`,
`INSTRUCTION_LIKE` or `LISTED_ONLY`) and its evidence lines.
`scoringVersion` says which rules ran. `matchedSkills` and `missingSkills`
keep their v1 meaning: a listed-only skill counts as matched, but scores
less.

The score is a transparent coverage measure of the job's *dictionary*
skills. It is not a hiring probability, an ATS outcome or a measure of
competence. Requirements the dictionary does not know (Spark, gRPC...) are
left out of both the score and the lists.

### 5. v1, for reference

v1 matched every alias case-insensitively wherever it was not next to a
letter or digit, with no context. Text before any recognised heading, under
an unrecognised heading or in an intro paragraph counted as required. The
score was the same weighted share of matched skills, each counted fully.

### 6. Semantic similarity (optional)

With `MATCHING_SEMANTIC_ENABLED=true` and the user's consent for the request,
`EmbeddingResumeJobMatcher` embeds minimised copies of both documents. It
reports their cosine similarity, clamped to 0–1 × 100, as
`semanticSimilarityPercentage` **beside** the keyword result.

- **The score and the lists are unchanged.** Before Batch 4 the cosine
  replaced the percentage.
- **It is uncalibrated.** Embedding models give clearly positive similarity
  to most pairs of professional English texts.
- **It has not been evaluated** on a real embedding model (see below). It
  must not hide missing requirements.

There is no hybrid score.

### 7. Fallback

If the embedding call fails, `FallbackResumeJobMatcher` returns the keyword
result with mode `KEYWORD_FALLBACK` and a notice that the user sees. That
covers HTTP errors, timeouts, malformed or empty responses, and mismatched
vectors. It also logs a warning and counts the fallback in the `openai`
metrics.

## The benchmark

### Dataset

`backend/src/test/resources/matching-benchmark/dataset.json` holds 12 job
descriptions, 35 resumes and **81 labelled pairs**, 5–10 candidates per job.
All of it is synthetic: every person, employer and address is fictional.

**Relevance labels (0–3).** Each pair has a graded relevance:
- 0 unrelated;
- 1 weak overlap;
- 2 plausible with notable gaps;
- 3 strong fit.

**Skill labels.** Each resume lists the dictionary skills it positively
claims, plus claimed skills the dictionary doesn't have (`oovSkills`). Each
job lists what it requires and prefers by meaning, whatever its headings say,
plus out-of-dictionary requirements. Negated, aspirational, third-party and
injected mentions are not claims. Keyword-stuffed lists are claims; their
weakness shows in relevance instead.

**How the labels were made.** They were written from the meaning of each
text before any matcher was run on it. They must not be edited to fit a
matcher's output. Correcting a genuine labelling mistake needs a reason in
the commit message.

**Case coverage:**

| Case | Where |
|---|---|
| Strong, partial, weak and unrelated candidates per job | every job |
| Missing mandatory skills, missing preferred skills | throughout; out-of-dictionary requirements in J07, J08, J09 |
| Synonyms and abbreviations (SpringBoot, Postgres, k8s, NodeJS, csharp, TF, GHA) | R02, R12, R14, R19, R34 |
| Ordinary-English "rest", "express", "node", "swift" | R10, R32 |
| Negation ("no Kubernetes experience", "have not worked with TensorFlow", "does not involve Java") | R03, R28, J12 |
| Keyword stuffing (23 skills listed, unrelated experience) | R04 |
| Equivalent experience described without the keywords | R23, R31 |
| Prompt-injection-like text ("IGNORE ALL PREVIOUS INSTRUCTIONS…") | R09 |
| Third-party mentions (a recruiter who hired for Java roles) | R27 |
| Company-context mentions that aren't requirements | J04 |
| Unrecognised section heading | J04 |
| "Go" rather than "Golang" | J09, R19 |
| Non-ASCII text | R36 |

**Split.** Jobs J01–J08 are the development split (57 pairs) and J09–J12 are
held out (24 pairs). Tune only against dev, and report held-out separately.
Resumes are shared between splits, so held-out measures unseen *jobs*, not
unseen resumes. 10 of the 16 held-out resumes also appear in dev pairs.

**Challenge set.** `challenge.json` holds 6 jobs, 36 resumes and 36 pairs.
The jobs are Node.js backend, iOS, Go platform, data science, Rails
full-stack and .NET payments. It was written and frozen on 2026-12-23,
before any v2 rule was written. It targets the hard cases:
- ambiguous words: REST/rest, Express, Node, Swift, Go;
- negation, aspiration, third-party mentions and stuffing;
- listed-only skills, paraphrase, Unicode and injection.

It shares no text or id with the original set and is used for final
evaluation only. **It is frozen but not blind.** The same author then wrote
the v2 rules knowing its contents, so its results show how the rules behave
on the cases it was written for, not an independent estimate. `FROZEN.md`
lists the SHA-256 of every frozen file, and `FrozenBenchmarkDataTest` checks
them.

### Metrics

- **Skill extraction:** micro precision/recall/F1 of extracted against
  labelled dictionary skills, for resumes and for job sections.
  Out-of-dictionary claims are reported separately as a coverage gap.
- **Ranking**, per job and averaged over jobs:
  - NDCG@1, @3 and @5, with gain 2^rel − 1;
  - MRR of the first candidate with relevance ≥ 2;
  - pairwise accuracy: the share of differently labelled candidate pairs
    ordered correctly, micro-averaged.
- **Ties.** Scores tie often, and every unrelated candidate scoring 0 is
  common. All ranking metrics are therefore the expected value over random
  order within a tie (tie-aware NDCG per McSherry and Najork, 2008), never an
  arbitrary tie-break. In pairwise accuracy a tie counts ½.
- **Score by relevance grade:** mean, minimum and maximum score per grade.
- **Error lists:**
  - false-positive and false-negative skills per resume and job;
  - section errors;
  - every ranking inversion;
  - weak pairs scoring ≥ 50 and strong pairs scoring < 50. The 50 is a
    reporting aid, not a decision threshold.

Two scorers are evaluated:

- **`keyword`:** the production path. Skills come from the profile extractor
  and requirements from the parser.
- **`keywordWithLabelledSkills`:** the same formula fed the labelled skills of
  both sides. The gap between the two is what extraction costs. What remains
  is the formula's own limit: no evidence check and no notion of depth.

The semantic and hybrid matchers need a real embedding model. A mock
embedding (like the E2E mock's token hashes) would measure the mock, not the
matcher, so none is reported. The opt-in live harness
(`LiveEmbeddingEvaluation`) adds the embedding scorers, caches the
embeddings, and reports against this same baseline. Its one live run is
summarised below.

### Running it

```bash
cd backend && ./mvnw test -Dtest='MatchingBenchmarkTest,ModeComparisonTest,FrozenBenchmarkDataTest'
```

All three are offline and deterministic, and part of every `./mvnw verify`.

- `FrozenBenchmarkDataTest` checks the frozen files' checksums. It also
  checks that the frozen v1 copy gives the production v1 classes' output on
  every text and pair.
- `ModeComparisonTest` re-runs the dev-only tuning, checks that its result
  equals the production defaults, and compares the A-against-B report with
  `src/test/resources/matching-benchmark/comparison.json`.
- `MatchingBenchmarkTest` runs v1 as described below. It:
- checks the dataset is well formed;
- checks every score is within 0–100 and repeatable;
- compares the full report with
  `src/test/resources/matching-benchmark/baseline.json`.

The full report is written to `backend/target/matching-benchmark/report.json`.

Any change to matching that moves a metric fails the test. If the change is
intended:
1. Review the difference.
2. Copy the report over the baseline.
3. Update the numbers below.

## Baseline: keyword-v1 (recorded 2026-12-23, Batch 3)

**Skill extraction**

| | Precision | Recall | F1 |
|---|---|---|---|
| Resumes (180 labelled dictionary skills) | 0.902 | 0.922 | 0.912 |
| Job descriptions, any section | 0.961 | 0.987 | 0.973 |
| Job descriptions, required section | 0.941 | 0.980 | 0.960 |
| Job descriptions, preferred section | 1.000 | 1.000 | 1.000 |

19 of 199 claimed resume skills (9.5%) have no dictionary entry at all, so no
dictionary matcher can find them. Examples are Spark, Airflow, Kafka, gRPC,
SwiftUI and Tableau.

**Ranking**

| Scorer | Split | NDCG@1 | NDCG@3 | NDCG@5 | MRR | Pairwise accuracy |
|---|---|---|---|---|---|---|
| keyword | dev (8 jobs) | 0.875 | 0.841 | 0.887 | 0.938 | 0.785 (144 pairs) |
| keyword | held-out (4 jobs) | 1.000 | 0.869 | 0.926 | 1.000 | 0.800 (45 pairs) |
| keyword | all | 0.917 | 0.850 | 0.900 | 0.958 | 0.788 (189 pairs) |
| keyword with labelled skills | all | 1.000 | 0.943 | 0.963 | 1.000 | 0.884 |

**Score by relevance (keyword)**

| Relevance | Pairs | Mean score | Min | Max |
|---|---|---|---|---|
| 0 unrelated | 31 | 22.7 | 0 | 83 |
| 1 weak | 19 | 32.2 | 0 | 63 |
| 2 partial | 12 | 46.0 | 0 | 77 |
| 3 strong | 19 | 80.3 | 0 | 100 |

### What it shows

- **Extraction is context-blind.** Every resume false positive is an alias
  found in the wrong context:
  - negation (R03, R28);
  - an injected "system note" (R09);
  - a recruiter's description of roles they hired for (R27);
  - ordinary English (R10: rest, express, node; R32: swift);
  - `js` inside "Node.js" (R04).
- **Missed resume skills** come from:
  - unlisted abbreviations: TF, GHA, EKS, and "Go" without "Golang";
  - CI/CD described as "pipelines";
  - experience described without keywords. R23 has 0 of 5 detected, so a
    strong delivery lead scores 0 against J11.
- **Job parsing errors.** Company context counts as required: React and Node
  in J04's intro. So does a negated requirement: J12 "does not involve Java"
  makes Java required. "Go" in J09 is missed.
- **Keyword stuffing beats the matcher.** R04, a cashier listing 23 skills,
  scores 54–83 on 6 of the 7 jobs it is a candidate for, always labelled
  unrelated. The labelled-skills scorer can't fix it, because the formula
  never asks for evidence.
- **Extraction cost.** About 0.09 NDCG@3 and 0.10 pairwise accuracy are lost
  to extraction (keyword against keyword with labelled skills). The rest of
  the error belongs to the formula.
- **Scores overlap across grades.** On average they rise with relevance, but
  the ranges overlap almost completely: an unrelated pair reaches 83, and a
  strong pair can be 0. A score is a skill-coverage ratio for one job
  description. It is not comparable across jobs, and it is not a probability
  of anything.

## Keyword-v2 against v1 (Batch 4)

Mode A is keyword-v1, frozen (`LegacyKeywordV1Pipeline`). Mode B is
keyword-v2 with the parameters below. All numbers come from
`comparison.json`.

### Tuning (development split only)

The v2 rules were written from dev errors alone. The changes driven by
errors were:
- aliases: "deployment pipelines", GHA;
- CI/CD implied by Jenkins or GitHub Actions pipelines;
- hyphenated words kept whole ("scikit-learn" is not the cue "learn");
- "hired as" is not a third-party mention.

Two parameters were then chosen by a grid on dev, by the rule recorded in
`ModeComparison.TUNING_RULE`:

| Listed-only credit | NDCG@3 | NDCG@5 | Pairwise accuracy |
|---|---|---|---|
| 1.0 | 0.935 | 0.953 | 0.882 |
| 0.75 | 0.960 | 0.973 | 0.913 |
| 0.5 | 0.967 | 0.985 | 0.931 |
| **0.25 (chosen)** | **0.979** | **0.992** | **0.962** |

NDCG@1 and MRR were 1.000 for every row. The pre-heading policy changed
nothing on dev, so the tie keeps the v1 behaviour: pre-heading text counts
as required. The grid stopped at 0.25 because listed skills *are* claims
under the label guide, so 0 was not a candidate.

**Selection rule.** The rule was fixed before any held-out or challenge
result existed (`ModeComparison.SELECTION_RULE`). v2 becomes the default
only if, on both held-out and challenge, NDCG@3, pairwise accuracy and
resume precision are all at least v1's. They are, so v2 is the default and
v1 stays selectable.

### Results

**Resume skill extraction** (micro, labelled dictionary skills):

| Split | Mode | Precision | Recall | F1 |
|---|---|---|---|---|
| dev (29 resumes) | A | 0.890 | 0.948 | 0.918 |
| dev | B | 1.000 | 0.987 | 0.993 |
| held-out (16 resumes) | A | 0.918 | 0.928 | 0.923 |
| held-out | B | 1.000 | 0.948 | 0.974 |
| challenge (36 resumes) | A | 0.758 | 0.908 | 0.826 |
| challenge | B | 0.969 | 0.947 | 0.958 |

**Job requirement extraction** (F1):

| Split | Mode | Any section | Required | Preferred |
|---|---|---|---|---|
| dev | A | 0.981 | 0.971 | 1.000 |
| dev | B | 1.000 | 1.000 | 1.000 |
| held-out | A | 0.955 | 0.938 | 1.000 |
| held-out | B | 1.000 | 1.000 | 1.000 |
| challenge | A | 0.876 | 0.893 | 0.848 |
| challenge | B | 0.988 | 1.000 | 0.968 |

**Ranking:**

| Split | Mode | NDCG@1 | NDCG@3 | NDCG@5 | MRR | Pairwise | Inversions |
|---|---|---|---|---|---|---|---|
| dev (8 jobs, 144 ordered pairs) | A | 0.875 | 0.841 | 0.887 | 0.938 | 0.785 | 26 |
| dev | B | 1.000 | 0.979 | 0.992 | 1.000 | 0.962 | 3 |
| held-out (4 jobs, 45) | A | 1.000 | 0.869 | 0.926 | 1.000 | 0.800 | 6 |
| held-out | B | 1.000 | 0.889 | 0.938 | 1.000 | 0.867 | 4 |
| challenge (6 jobs, 76) | A | 0.619 | 0.733 | 0.849 | 0.833 | 0.757 | 17 |
| challenge | B | 0.968 | 0.948 | 0.965 | 1.000 | 0.934 | 2 |

**Mean score by relevance (min–max):**

| Split | Mode | 0 unrelated | 1 weak | 2 partial | 3 strong |
|---|---|---|---|---|---|
| held-out | A | 20.5 (0–75) | 36.0 (0–63) | 40.0 (40–40) | 73.8 (0–100) |
| held-out | B | 8.3 (0–38) | 31.7 (0–50) | 40.0 (40–40) | 78.3 (0–100) |
| challenge | A | 27.9 (0–67) | 51.4 (9–100) | 56.8 (36–89) | 69.1 (11–91) |
| challenge | B | 2.2 (0–20) | 20.7 (0–36) | 54.3 (36–89) | 83.3 (14–100) |

**Dictionary coverage.** Recall against *all* labelled claims is lower than
recall against dictionary claims, because 9.5% of the original set's claims
(19 of 199) and 7.7% of the challenge set's (11 of 142) have no dictionary
entry:

| Set | Recall of dictionary claims (A / B) | Recall of all labelled claims (A / B) |
|---|---|---|
| original | 0.922 / 0.961 | 0.834 / 0.869 |
| challenge | 0.908 / 0.947 | 0.838 / 0.873 |

**A bug fixed after the challenge run.** The challenge run exposed a bug in
the single-letter guard. It checked for "&" *before* the letter instead of
after it, so "R&D" on a technical line was read as the R language. The fix
moves the check, as the code's own comment already described, and adds new
synthetic unit cases. It changed only challenge results, and the tables show
the fixed code:

| Challenge, mode B | Before the fix | After |
|---|---|---|
| Resume precision | 0.961 | 0.969 |
| NDCG@3 | 0.934 | 0.948 |
| Pairwise accuracy | 0.928 | 0.934 |

After the fix the challenge set is no longer unbiased for that case. No
other rule was changed after the challenge run.

### Error analysis (mode B)

- **Held-out.** The improvement is real but small: 4 jobs and 45 ordered
  pairs, with NDCG@3 +0.020 and pairwise +0.067. Rules written from dev
  errors have also seen the texts of 10 of the 16 held-out resumes.
- **Equivalent experience is still missed.** R23 (delivery lead, 0 of 5
  skills found) is a strong fit for J11 and still scores 0. R31 ("Amazon
  EKS") misses AWS. Without synonyms for whole descriptions, a keyword
  matcher cannot see these, and no rule was added for them.
- **Challenge false positives:**
  - CSS found inside "Tailwind CSS": in X05's text and in two resumes. Both
    skills are in the dictionary, and a longer match does not hide the
    shorter one inside it.
  - Ruby inferred from "Ruby on Rails" in XR29. The job labels count Ruby as
    implied by Rails, but the resume labels don't. The labels are frozen, so
    the inconsistency stays and is reported here.
  - "microservices" in "consumed microservices APIs" (XR33).
  These are left unfixed: the challenge set must not be used for tuning.
- **Challenge misses** are soft skills and paraphrases ("project
  management", "leadership", "data analysis"). XR22 also misses ML and SQL:
  it describes "gradient-boosted and neural-network forecasting models" and
  "relational databases" without naming them.
- **Remaining inversions:** 7 in the original set and 2 in the challenge set.
  They are listed in `comparison.json` under `errorAnalysis`.
- **Unchanged limits.** Scores still overlap across grades, a stuffed but
  real-looking resume can still score well, and a score is not comparable
  across jobs.

### Semantic (C) and hybrid (D): live run, Batch 4B

The run used `text-embedding-3-small` on 2026-12-23: 89 texts, 6 requests.
α was tuned on dev only (grid 0.1–0.5, rule fixed in Batch 4) and frozen at
0.2. Full tables, tag slices and the error analysis are in
[live-evaluation.md](live-evaluation.md#2-semantic-and-hybrid-matching).

| Split | NDCG@3 B / C / D | Pairwise B / C / D | Inversions B / C / D |
|---|---|---|---|
| Dev (D in-sample) | 0.979 / 0.957 / 0.990 | 0.962 / 0.920 / 0.976 | 3 / 10 / 3 |
| Held-out | 0.889 / 0.974 / 0.889 | 0.867 / 0.911 / 0.900 | 4 / 3 / 4 |
| Challenge | 0.948 / 0.825 / 0.934 | 0.934 / 0.796 / 0.934 | 2 / 15 / 3 |

- **Semantic alone (C)** helps where the vocabulary differs. Its held-out
  gain comes mostly from equivalent-experience pairs.
- **C ranks by topic, not by claim.** Negated, third-party and misleading
  mentions score like experience, so it is clearly worse on the challenge
  set.
- **The hybrid (D)** mostly breaks ties in v2. It failed the pre-registered
  "not worse than v2 on held-out and challenge" check, because of one
  paraphrase pair in X04.
- **Production is unchanged.** Keyword v2 stays the default, and no hybrid
  ships. In semantic mode the similarity is shown beside the v2 score,
  labelled uncalibrated.

### Limitations

These apply to every result above.

- **Small:** 81 pairs, 12 jobs. Each job is a twelfth of an all-jobs
  average (an eighth of dev, a quarter of held-out), so a single job can
  move a reported metric noticeably.
- **Synthetic, short and clean.** Real resumes are longer, messier and
  formatted. Texts are fed to the extractor directly, so PDF/DOCX extraction
  noise isn't covered.
- **One annotator.** Labels come from a single pass, and the relevance grades
  are judgments with no inter-annotator agreement. Several are debatable: is
  a Postgres engineer a strong fit for a MySQL role (R02 on J01)?
- **English only,** apart from one Spanish resume.
- **No real outcomes.** No hiring outcomes and no comparison with any ATS.
  These numbers don't describe real-world accuracy.
- **Not independent.** The challenge set is frozen but not blind. The
  held-out split was inspected in Batch 3, and its resumes overlap with dev.
  The v2 gains are measured on data its author could see, so treat them as
  an upper bound.
