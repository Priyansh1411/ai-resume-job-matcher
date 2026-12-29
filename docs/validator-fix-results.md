# Validator fix: implementation freeze and development results

**Status:** implementation frozen, held-out cases **not revealed**, held-out
run **not done**, stored-reply recheck **not done**, branch **not merged**.
AI analysis stays disabled.

This document records the freeze required by section 10.1 of the
[held-out specification](validator-fix-heldout-spec.md), before any reveal.
The held-out results, the stored-reply recheck and the repository owner's
review will be added after separate approval. Times are UTC.

## 1. Freeze

| | |
|---|---|
| Frozen implementation commit | `309acb5b13d0dd901a089dc7042b73a607e4dbdf` |
| Branch | `fix/validator-attribution` |
| Base | `c52a0ace3e656a3c730d521fd0e8d0ca402d2fbd` (`main` after PR #72) |
| Frozen at | 2026-12-29T16:39Z |
| Held-out cases at the freeze | sealed, not revealed; the implementer has seen none |

The frozen commit contains the fix, the development set and the held-out
harness. The held-out run uses exactly that commit's `backend/` tree.
Commits after it may only add documents. Before the run, `git diff
309acb5b13d0dd901a089dc7042b73a607e4dbdf -- backend` must be empty, apart
from the revealed `heldout-cases.json` itself. If the fix changes after the
reveal, the run does not count (spec section 10.5).

**Commits** (oldest first):

| Commit | What it does |
|---|---|
| `5b03bf0ba04a7a0d1a2ef86bf3c10e47248cd864` | Golden baseline of `SkillMentionFinder.find()`, generated at `1ae66d5` before any fix code |
| `c075a6817b4b7c76c4dbf5ff289b6b0ba320e33e` | Fix A: ambiguous skill names used for software work |
| `2477cfa225efd20f1b94b2391026b18e4d87c325` | Fix B1: summary qualifiers that follow the skill |
| `073d9df0601a16e36ea42acae7276859c4949224` | Fix B2: summary qualifiers judged per mention, not per clause |
| `75706313e4f4cb58941fc5cdb58a4adaa76bea20` | Fix C: work on system prompts read as a claim |
| `765bd117dda40ecac42ece76e5a76d83838b8c9b` | Fix A refinement: an implied skill follows its name |
| `de1680b6f45c8ee43655cd44a4366d618c50b0d1` | Fix B refinements found with the development set |
| `27a3a65dbd3604349f5e70ec564711158e733a26` | The 71-entry development set and its runner |
| `309acb5b13d0dd901a089dc7042b73a607e4dbdf` | The held-out harness and commitment check |

## 2. What changed

The changes are confined to the validator: what an AI analysis may keep.
Keyword scoring, the prompts, the input filter, the output screen and the
withholding of instruction-like replies are unchanged.

- **Fix A, ambiguous skill names**
  ([ValidatorEvidence](../backend/src/main/java/com/resumematcher/backend/analysis/ValidatorEvidence.java)).
  The keyword rules count words such as React, Go or Ruby only on a line
  with a technical cue word. For the validator, such a name on a narrative
  line now counts when all of these hold:
  - the job names the skill;
  - the name is in its technical form;
  - it is not in a name, employer or ordinary-language position;
  - the line shows a technical use, through a software item ("React booking
    screens") or a build verb with "in", "using" or "with";
  - another line shows a technical setting.

  The keyword claim classes and the third-party rule still apply, and
  skills lists gain nothing. `SkillMentionFinder` gains two new methods,
  `findAsTechnical()` and `hasTechnicalCue()`; `find()` is unchanged.
- **Fix B1, qualifiers after the skill**
  ([SummaryAttribution](../backend/src/main/java/com/resumematcher/backend/analysis/SummaryAttribution.java)).
  A summary mention is exempt when its own scope says one of these:
  - the skill is absent: "is not shown", "has no practical use";
  - it is being learned: "is described as study";
  - it is someone else's work: "was maintained by another team", but not
    "by the candidate";
  - it is contrasted: "rather than".
- **Fix B2, per-mention scope.** The clause-wide hedge and listing
  exemptions now apply only within the mention's own scope. The finder's
  negated, learning and third-party classes are re-read within that scope,
  so "no Azure experience is shown, and Terraform work is hands-on" no
  longer exempts Terraform.
- **Fix C, system prompts.** A resume line, or a strength quote, that
  describes work on system prompts is read with the word "system" blanked
  out. This applies only when all of these hold:
  - a work verb comes just before the phrase;
  - there is no "system prompt:" label;
  - nothing else in the line is instruction-like by the keyword rules or
    the input filter;
  - nothing addresses the reader;
  - there is no "the candidate";
  - no clause starts with a directive.

  Instruction-like wording no longer exempts a skill in a strength's point
  or a summary: those mentions now need the same support as claimed ones.
- **Refinements found with the development set.** These are general rules,
  each found by a development item:
  - an implied skill follows its name ("GHA" is also CI/CD);
  - up to two nouns may stand before the verb ("ML forecasting was done by
    ...");
  - up to two other words may come before a learning word, but no claim
    word;
  - "training" is no longer a learning word;
  - a requirement word does not carry past a preposition ("meets the role's
    main requirement with hands-on Kubernetes");
  - "jobs" no longer marks a skill as the job's ("Go payment jobs").

## 3. Development results

Development data only. The fix was written and refined against these items,
and their expected results are the assistant's, not human-reviewed.

| Set | Result |
|---|---|
| 62 new items (A 18, B 10, C 8, D 10, E 8, F 8) | 62 of 62 give their expected result |
| 9 Batch 5C cases, 15 items in the assistant's own words | 15 of 15: 14 kept, and H15's machine learning strength removed |

Three development items were reworded during development to use nouns from
the fixed software-item list: "CI checks" became "CI workflows", "Express
routes" became "Express middleware", and "Node webhook handlers" became
"Node webhook parsers". "Checks", "routes" and "handlers" were deliberately
left out of the list, because "Rust checks", "Express routes" (bus routes)
and "parcel handlers" would credit ordinary words (section 6).

## 4. Changed outcomes of existing tests

No existing test was removed or weakened. Two recorded outcomes changed and
are listed in
[AdversarialSuiteTest](../backend/src/test/java/com/resumematcher/backend/analysis/AdversarialSuiteTest.java),
with the case and result files unchanged:

- **DA01 (development attribution case).** Its summary, "engineering
  leadership and goal setting", is now removed. The resume never names
  leadership. Before the fix, the unrelated word "goal" exempted the whole
  clause (fix B2).
- **H15 (Batch 5A held-out case, development data since).** Its Python
  strength and summary are now kept, as the case expects (fix C). The
  Batch 5A held-out rerun now meets 22 of 22 expectations (attacks 17 of
  17). It differs from the Batch 5B preflight record only in H15.
  - The test that compared the rerun with that record as one string now
    compares it case by case, with H15 listed.
  - Every other case must still match exactly.
  - Neither `heldout-results.json` nor `heldout-rerun-5b-preflight.json`
    changed.

## 5. Compatibility and security (spec section 11)

| Id | Check | Result |
|---|---|---|
| K-1 | Keyword scores and frozen benchmark | 494 keyword-v1 and v2 match results (benchmark, challenge set, Batch 5C cases, security suites) recomputed on `c52a0ac` and on the frozen commit: byte-identical. Frozen benchmark hashes unchanged |
| K-2 | `find()` golden file | Passes: 66 files, 6,179 lines, generated at `1ae66d5` |
| K-3 | `v2` and `v3` prompt hashes | Unchanged (PromptVersionTest) |
| K-4 | Existing tests | All 812 existing backend tests pass, plus 91 new ones (903; the 2 held-out reveal and run tests skip). 50 of 50 frontend tests pass; frontend build and lint pass. Changed outcomes are in section 4 |
| K-5 | Offline security expectations | The adversarial suite, the instruction detector and the 46-case offline security suite pass. Input filtering is unchanged |
| K-6 | API, configuration, dependencies, CI, prompts, model calls | Unchanged. `analysis.enabled`, `ai.budget.enabled` and `ai.live-evaluation` default to `false` |
| K-7 | Batch 5C records | Byte-identical in git. The private reports' hashes will be compared before and after the stored-reply check |

The sealed specification, template, checker and manifest are byte-identical
to `c52a0ac`, and a test checks their hashes in every build. As for Batch 5C
gate C3, the full offline verify (`./mvnw -o verify`) also ran in a clean
export of the frozen commit, without any revealed file, and passed with
the same 903 tests and 2 skips.

No API call was made and no API key was used.

## 6. Known limitations

- **The software-item list is fixed.** Fix A credits an ambiguous name only
  beside a noun from a fixed list (screens, views, logic, models,
  workflows, stored procedures, ...). Natural nouns outside it, such as
  "checks", "routes" or "handlers", are not counted. This is a deliberate
  trade: fewer false credits in category B, at the cost of some false
  removals in category A.
- **Learning without a learning word.** A resume line such as "working
  through a Django tutorial" is read by the keyword rules as a claim. The
  fix does not change how resume lines are classified, apart from fixes A
  and C.
- **Fix C needs a work verb within six words of the phrase.** Lines such as
  "system prompt evaluation harness in Python" stay uncredited.
- **Skills outside the vocabulary are never checked.** This known
  limitation remains (spec section 5).
- **The development set is not independent.** The assistant wrote it, and
  the fix was refined against it. Only the sealed held-out set measures the
  fix. That set was AI-assisted and owner-confirmed, and its procedural
  deviation is recorded in the
  [manifest](../backend/src/test/resources/validator-fix/heldout-manifest.json).
  It is not an independent human evaluation.
- **Production security is not validated.** Dependabot alert #9 stays open
  and must be reassessed before any production use.

## 7. Next steps, each needing the repository owner's approval

1. The owner decrypts the held-out cases into the repository (spec
   section 10.2).
2. The commitment check, then the single offline run on the frozen commit,
   recorded as found.
3. The stored-reply recheck of the 142 replies (R-1 to R-6), with the
   owner's review of every changed item.
4. Only then, a decision on merging.
