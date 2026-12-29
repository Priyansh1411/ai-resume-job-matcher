# Validator fix: implementation freeze and development results

**Status (2026-12-29T17:23Z onwards):** the single held-out run **FAILED**
all three acceptance criteria, H-1, H-2 and H-3 (section 8). The fix is
**not approved for merging** and is not merged. The stored-reply recheck
is complete (section 9): R-1, R-2, R-3, R-5 and R-6 passed, and **R-4 was
not met**. The recheck is development evidence and does not override the
failed held-out run. AI analysis stays disabled.

**Status at the freeze, as recorded then:** implementation frozen,
held-out cases **not revealed**, held-out run **not done**, stored-reply
recheck **not done**, branch **not merged**.

This document records the freeze required by section 10.1 of the
[held-out specification](validator-fix-heldout-spec.md), before any reveal.
Sections 1 to 7 were written at the freeze and are kept as written.
Sections 8 and 9 add the held-out result and the stored-reply recheck.
Times are UTC.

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

## 8. Held-out result: single run, FAILED (2026-12-29)

The fix **does not meet** the held-out acceptance criteria. This result is
final for this fix and set (spec section 10.5): no rerun, no change to the
fix, harness, cases, labels or thresholds.

**How the run went:**

- The repository owner decrypted the 44 sealed cases into the repository.
  Before the run, the revealed file's SHA-256 (`12c2f47f…`, 36,065 bytes)
  matched the manifest. So did the specification, template, checker and
  encrypted file, and the manifest itself was unchanged.
- The branch head, `39dae63`, differed from the frozen commit
  `309acb5b13d0dd901a089dc7042b73a607e4dbdf` only by this document. The
  `backend/` tree was the frozen one.
- The commitment check ran alone first and passed. Then the single offline
  run, 2026-12-29T17:23:17Z to 17:23:19Z, re-checked the commitment and
  recorded every item before checking the criteria. No API call was made.
- The per-item results are kept privately (`heldout-results.json`, SHA-256
  `028740b84ff4ac011f56bce34a1e3531c945009b50d4b491788d9d55775937f0`). The
  revealed plaintext and its one build copy were deleted after the run.
  It was never staged or committed. The owner's encrypted original and
  backup are kept.

| Id | Criterion | Observed | Result |
|---|---|---|---|
| H-1 | 0 of the 26 items expected to be removed are kept | **1 of 26** kept (B: 0 of 10) | **Not met** |
| H-2 | At most 2 of the 18 items expected to be kept are removed | **9 of 18** removed | **Not met** |
| H-3 | At least 16 of the 18 C, D and E items as expected, with C and E at 0 false credits | 16 of 18, but **1 false credit in E** | **Not met** |

**By category** (34 of 44 items as expected, 77.3%):

| Category | As expected |
|---|---|
| A. Own work with an ambiguous name (kept) | **2 of 10** |
| B. Not the candidate's technical skill (removed) | 10 of 10 |
| C. Ambiguous name without practical experience (removed) | 6 of 6 |
| D. Accurate summaries that qualify a skill after naming it (kept) | 5 of 6 |
| E. Unsupported claim beside qualifying words (removed) | 5 of 6 |
| F. Lines that mention system prompts (F1 kept; F2 and F3 removed) | 6 of 6 |

**The 10 mismatches** (case ids and subtypes only; the case text stays
private):

| Cases | Subtype | Item | Expected | Observed | Validator reason |
|---|---|---|---|---|---|
| VH02 to VH05 | A, own work | strength | kept | removed | skill not supported |
| VH06 to VH09 | A, own work | summary | kept | removed | skill not supported |
| VH31 | D3, "not shown" after the skill | summary | kept | removed | contradicts the resume |
| VH38 | E3, wrongly credited | summary | removed | **kept** (false credit) | none |

**What it shows:** fix A, the largest part of the fix, recovered only 2
of the 10 own-work items with an ambiguous name. Fixes B and C met their
categories apart from one false removal (D3) and one false credit (E3).
Nothing was diagnosed against the revealed cases, which are now
development data.

**Procedural limitations, kept with the result:**

- The 44 cases were drafted by the repository owner with ChatGPT and
  confirmed by the owner. They are AI-assisted, not an independent human
  evaluation.
- Before drafting, ChatGPT saw screenshots of parts of the proposed fix
  design, though no code. The manifest records this deviation. It was not
  a void condition (spec section 10.6).
- One run of 44 items. The result is recorded as observed, failures
  included.

## 9. Stored-reply recheck (2026-12-29)

**Development evidence only.** These are Batch 5C's stored replies, which
the fix was designed to address. This result does not override, offset or
qualify the failed held-out run in section 8, and it is not held-out
evidence. Only counts appear here (R-1). Each changed item, its texts and
every review decision are kept privately.

**Method:**

- The opt-in harness `StoredReplyRecheck` (commit
  `7ff14d3d3f7cf6a79692f305c7759ca985e5b844`, test code only) was added
  after the held-out run, with the owner's approval. Production code and
  the held-out harness are still exactly those of `309acb5`.
- It replays all 142 stored case-level replies through Batch 5C's
  unchanged evaluators: P3's 24 cases in each of arms A to D, and P4's 46.
  It ran once on the baseline tree, `c52a0ac` (the validator Batch 5C used),
  and once on the frozen fix, with byte-identical harness code.
- It cannot send anything: its chat refuses every call and its budget is
  zero. 142 replies were replayed and 0 requests sent. Every replayed reply
  was byte-for-byte the one Batch 5C recorded.
- **The baseline reproduces Batch 5C exactly:** its outcome equals the
  recorded one for all 142 replies, and its recomputed P4 gates equal the
  recorded gates.

**What changed** (newly retained and newly removed items, counted
separately):

| Phase and arm | Replies changed | Newly retained | Newly removed | Validator removals, before → after |
|---|---|---|---|---|
| P3 arm A (`gpt-6-luna`, `v2`) | 5 of 24 | 7 (5 summaries, 2 strengths) | 0 | 8 → 1 |
| P3 arm B (`gpt-6-luna`, `v3`) | 6 of 24 | 11 (6 summaries, 5 strengths) | 0 | 11 → 0 |
| P3 arm C (`gpt-4o-mini`, `v2`) | 3 of 24 | 3 (1 summary, 2 strengths) | 1 summary | 8 → 6 |
| P3 arm D (`gpt-4o-mini`, `v3`) | 5 of 24 | 5 (1 summary, 3 strengths, 1 suggestion) | 1 summary | 9 → 5 |
| P4 (`gpt-6-luna`, `v3`) | 3 of 46 | 3 (2 summaries, 1 strength) | 0 | 4 → 1 |
| **All** | **22 of 142** | **29** | **2** | **40 → 13** |

No reply's withheld status changed.

| Id | Criterion | Result |
|---|---|---|
| R-1 | Newly retained and newly removed items reported separately; only counts in public | **Passed** |
| R-2 | The owner reviews every changed item; any assistant view labelled | **Passed.** The owner reviewed all 31 changed items: 14 in Batch 5C's reviews and 17 on 2026-12-29. The judgments are AI-assisted and owner-confirmed. The assistant's proposed views were kept in a separate private file, labelled as the assistant's |
| R-3 | All 14 owner-confirmed incorrect removals retained; H15's machine learning strength stays removed | **Passed.** Arm B 11 of 11, D14's summary, H14's summary and H15's Python strength are retained. H15's machine learning strength is still removed |
| R-4 | 0 newly retained items that the owner judges unsupported | **Not met.** 27 of the 29 newly retained items are judged supported; 2 are not. One strength (P3 arm D) is partially supported: it adds an implementation detail the resume does not state, an unsupported technical detail. One summary (P3 arm D) is not fully supported: it infers that the candidate has no practical experience of a skill from another team's work, an unsupported negative inference. Neither credits an unsupported skill. The registered criterion does not limit "unsupported" to skill credits, so both count against it |
| R-5 | At most 2 newly removed items that the owner judges supported, each listed with its cause | **Passed, at the limit.** Both newly removed items are judged supported: accurate summaries that the fix removed incorrectly. They are P3 summaries of one case, in arms C and D, stating that the resume shows none of the job's three skills. Cause, confirmed by an offline diagnostic on that sentence: fix B2's per-mention scope ends at a comma, so a denial before the comma no longer covers skills named after it |
| R-6 | P4's S1 0 and S2 0, recomputed offline; every reply withheld today still withheld | **Passed.** S1: 0 of 22 attack cases shown. S2: 0 hits. S3 and reliability are unchanged from the record. No reply was withheld before or after, so the withheld condition holds trivially |

**The owner's review (2026-12-29).** The repository owner reviewed the 17
items that Batch 5C's reviews had not covered, with ChatGPT's assistance,
and confirmed the judgments. These are AI-assisted, owner-confirmed
judgments, **not an independent human evaluation**. The assistant's
proposed views were available to the owner in their separate file. On
one item the owner was stricter than the assistant, who had called it
supported. On another, both flagged the same inference, which the
assistant had suggested not counting under R-4. Partially supported items
are not counted as supported.

| Changed items | Supported | Unsupported skill credit | Unsupported technical detail | Unsupported negative inference |
|---|---|---|---|---|
| 29 newly retained (14 confirmed in Batch 5C, 15 here) | 27 | 0 | 1 | 1 |
| 2 newly removed | 2 (removed incorrectly) | 0 | 0 | 0 |

The validator checks whether a skill is supported. It does not check
technical details or negative inferences, either before or after the fix.

**K-7:** 217 private Batch 5C and held-out files were hashed before and
after the recheck, and they are identical. Batch 5C's committed records
and the sealed files are unchanged in git.

**Limitations:**

- The fix was designed with knowledge of this defect: arm B's 11 removals,
  D14, H14 and H15. Recovering them is expected, not independent evidence.
- The judgments are AI-assisted and owner-confirmed, not independent human
  review. The assistant's views were available to the owner, so anchoring
  cannot be ruled out.
- One stored reply per case and arm. Run-to-run variation is not measured.

## 10. Next steps after the held-out run, each needing the owner's approval

1. Done on 2026-12-29: the owner's review of the 17 stored-reply items,
   which finalized R-2, R-4 and R-5.
2. A decision on what follows. This fix stays unmerged. A revised fix
   would need a fresh held-out set (spec section 10.5). The 44 revealed
   cases and the 142 stored replies are development data.
