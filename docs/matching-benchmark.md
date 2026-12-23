# Matching: how it works, and how well

This describes how a resume is matched to a job description, and the
benchmark that measures it. The benchmark is a small synthetic regression and
comparison tool. Its numbers are **not** hiring probabilities, ATS accuracy,
or a measure of how the matcher performs on real resumes.

## How matching works

### 1. Skills in a resume

`SkillKeywordMatcher` looks for every alias of the 70 canonical skills in
`backend/src/main/resources/skills/skill-dictionary.json`, case-insensitively:

- languages, frameworks and databases;
- cloud and DevOps tools;
- web technologies, data and ML tools;
- methods (agile, scrum) and soft skills.

An alias matches only where it isn't next to a letter or digit, so `c++`,
`c#`, `.net` and `ci/cd` work. A punctuation neighbour does not stop a match.

Some aliases are short or ordinary English words:
- `js`, `ts` and `ml`;
- `node`, `rest` and `express`;
- `swift`, `rails` and `oracle`;
- `communication`, `leadership` and `teamwork`.

Go is matched only as `golang`, and R only as `r programming`. Matching
ignores context entirely: "no Kubernetes experience" or "recruited for Java
roles" still count as claims.

The skills found at upload are stored with the resume, as its profile.

### 2. Requirements in a job description

`JobDescriptionRequirementParser` splits the text into lines.

- **Required section:** a line that is only a heading like *Requirements*,
  *Required qualifications*, *Required skills*, *Must have* or
  *Minimum/Basic qualifications* starts it.
- **Preferred section:** a heading like *Preferred*, *Nice to have*, *Bonus
  points* or *Good to have* starts it.
- **Everything else:** text before any heading, under an unrecognised heading
  (e.g. *What you'll bring*) or in an intro paragraph counts as **required**.
- **Both sections:** a skill in both counts as required.

The same dictionary then extracts the skills of each section.

### 3. The keyword score (default)

`KeywordResumeJobMatcher`:

```
score = round(100 × (2 × matched required + 1 × matched preferred)
                  / (2 × required + 1 × preferred))
```

It is the weighted share of the job's *dictionary* skills found in the
resume's skill set. If the job description contains no dictionary skill, the
score is 0 with empty lists.

Nothing else counts:
- years, seniority or recency;
- how a skill was used;
- requirements the dictionary doesn't know, such as Spark or gRPC. These are
  silently left out of both the score and the missing list.

### 4. The semantic score (optional)

With `MATCHING_SEMANTIC_ENABLED=true`, `EmbeddingResumeJobMatcher` embeds the
whole resume text and the whole job description. It replaces **only the
percentage** with their cosine similarity, clamped to 0–1 × 100. The
matched/missing skill lists still come from the keyword matcher.

That is why the score and the lists can disagree, for example 85% next to
"missing: kubernetes, aws", or every listed skill matched and 60%. They
measure different things:

- **The lists** are dictionary-skill coverage.
- **The score** is overall textual similarity of topic and vocabulary, across
  the entire text, including what the dictionary doesn't know.

Raw cosine similarity is also uncalibrated. Embedding models give clearly
positive similarity to most pairs of professional English texts, so
unrelated resumes rarely score near 0 and strong ones rarely near 100. The
two percentages are on different scales and are never combined or
normalised.

### 5. Fallback

If the embedding call fails, `FallbackResumeJobMatcher` returns the keyword
result instead. That includes HTTP errors, timeouts, malformed or empty
responses, and vectors of different lengths. It logs a warning and counts the
fallback in the `openai` metrics. The user is not told, so the score silently
changes scale. The E2E `ai` suite exercises every failure mode against a mock
provider.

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
unseen resumes.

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

The semantic and hybrid matchers are not evaluated, because that needs a real
embedding model. A mock embedding (like the E2E mock's token hashes) would
measure the mock, not the matcher, so none is reported. The harness
(`MatchingBenchmark`) takes any `(job, resume) -> score` function. A future
live run adds an embedding scorer behind an explicit opt-in, caches the
embeddings, and is reported against this same baseline.

### Running it

```bash
cd backend && ./mvnw test -Dtest=MatchingBenchmarkTest
```

It is offline and deterministic, and runs in well under a second. It:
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

## Baseline: keyword matcher (recorded 2026-12-23)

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

### Limitations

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
