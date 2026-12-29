# Validator v4 (structured verified claims): Phase 0 feasibility evaluation

> **Status (2026-12-29 UTC): CLOSED.** The Phase 0 feasibility gate
> **failed** under every pre-fixed verifier policy. Phase 1 (the v4
> specification) was not started. The repository owner accepted these
> results and closed the v4 experiment on 2026-12-29. AI analysis stays
> disabled.
>
> An AI assistant (Claude Code) carried out this evaluation at the
> repository owner's request. It is not an independent or human evaluation.

## 1. Background

- **The first validator fix was rejected.** Its single held-out run failed
  H-1, H-2 and H-3
  ([acceptance criteria](validator-fix-heldout-spec.md#11-acceptance-criteria)).
  The repository owner closed that experiment and rejected it for merging.
  - It is preserved, unmerged, on the branch `fix/validator-attribution`.
  - The frozen implementation is commit `309acb5`. The results are in
    `docs/validator-fix-results.md` on that branch, at commit `9ae1f1d`.
  - Nothing in this document changes that branch, its results or its
    criteria.
- **The proposed v4 design (Option B, "verified claims"):**
  - The model would return structured claims: a job skill, a stance and
    cited resume line IDs.
  - A deterministic verifier would check each cited line with the unchanged
    `SkillMentionFinder.find(line, technicalContext)`.
  - The server would render all user-facing text from templates.
  - It would be an additive v4 prompt version, off by default.
  - A model citation would be treated as a proposal, never as proof.
- **What was approved.** The repository owner approved Phase 0 (a read-only
  diagnosis with a feasibility gate) and Phase 1 only if the gate passed. The
  gate exists so that the project would not commit to the estimated 7–9
  working days without evidence that the design could meet the criteria.

## 2. Data handling

- **The 44 cases are development data only.** These are the cases sealed in
  PR #72 and revealed by the single held-out run on 2026-12-29.
  - They are not held-out evidence for this work.
  - They must not be used as held-out evidence for any later version.
- **How the cases were accessed.**
  - The repository owner decrypted them on 2026-12-29 into a private,
    owner-only folder outside the repository.
  - The owner verified them against the committed manifest (cases SHA-256
    `12c2f47f…`, 36,065 bytes).
  - **The assistant read the case text during the diagnosis.** It appears in
    the assistant's local session record on the owner's machine. It is not
    in the repository, and none is reproduced here.
- **Cleanup afterwards.**
  - The plaintext, its folder and every scratch program and build were
    deleted.
  - A hash search found no remaining plaintext copy.
  - The encrypted original and its backup were verified unchanged (SHA-256
    `bf941e43…`).
- **What was not used.**
  - No API was called and no model output was produced or used.
  - The 142 stored Batch 5C replies were not re-run. They remain legacy and
    development evidence only.
- **Where the scratch programs ran.**
  - The measured baseline in section 3.1 and the P1–P3 estimates in
    section 3.3 used the accepted `main` code at `c52a0ac`, compiled outside
    the repository.
  - The historical trace in section 5, and the informational word-list
    estimate in section 3.3, needed the rejected fix's code. They used the
    frozen build of `309acb5`.

## 3. Results

These are three different kinds of result. Do not compare them as if they
came from the same procedure.

- **3.1 Measured.** This is the validator in `main` today, run on the 44
  cases.
- **3.2 Historical.** This is the rejected fix's single held-out run, as
  recorded at the time.
- **3.3 Simulated.** These are estimates of a v4 verifier. No v4 code or
  model output exists.

Each row reports four things:
- the items with the expected result, by category;
- false credits: H-1 requires 0 of 26;
- false removals: H-2 requires at most 2 of 18;
- the C, D and E items with the expected result: H-3 requires at least 16 of
  18, with no false credit in C or E.

| Configuration | Kind | A | B | C | D | E | F | Total | False credits | False removals | C/D/E |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `main` validator (`c52a0ac`, v3) | 3.1 measured | 1/10 | 10/10 | 6/6 | 4/6 | 2/6 | 4/6 | 27/44 | 6 | 11 | 12 (4 C/E credits) |
| Rejected fix (`309acb5`, v3) | 3.2 historical | 2/10 | 10/10 | 6/6 | 5/6 | 5/6 | 6/6 | 34/44 | 1 | 9 | 16 (1 E credit) |
| v4, policy P1 | 3.3 simulated | 0/10 | 10/10 | 6/6 | 3/6 | 5/6 | 4/6 | 28/44 | 1 | 15 | 14 (1 E credit) |
| v4, policy P2 | 3.3 simulated | 10/10 | 2/10 | 6/6 | 3/6 | 5/6 | 4/6 | 30/44 | 9 | 5 | 14 (1 E credit) |
| v4, policy P3 | 3.3 simulated | 10/10 | 2/10 | 6/6 | 3/6 | 5/6 | 4/6 | 30/44 | 9 | 5 | 14 (1 E credit) |

Every row fails H-1, H-2 and H-3.

### 3.1 Measured: the `main` validator

- **How it was run.** The harness was the same as the held-out run's:
  - each case's item was placed in an otherwise empty v3 reply;
  - the reply was checked by the unchanged `GroundedAnalysisGenerator`,
    together with the v2 keyword requirement check;
  - no model was called.
- **The result is deterministic,** but it was measured after the reveal, on
  development data. It is not a held-out result for `main`.
- **What it shows.** The validator now in `main` has 6 false credits on these
  cases. This is a further reason to keep AI analysis disabled.

### 3.2 Historical: the rejected fix

This row repeats the recorded held-out result, unchanged. The two runs used
the same harness, but the `main` row was measured later, on cases that had
already been revealed. The difference between the rows is not evidence of
cause.

### 3.3 Simulated: v4 verifier policies

**How the claims were simulated.** For each case, the simulated model made
the claims its item asserts:
- In A, B, C, E and F, the claim is that the focus skill is "demonstrated".
- In D, the focus skill has the case's expected stance (learning, someone
  else's work, negated or absent). Every other skill the summary names is
  "demonstrated".

**How citation and verification worked.**
- Each claim cites the best possible line: the quoted line for a strength,
  otherwise the first shown line that names the skill.
- An item counts as retained only if every one of its claims verifies.
- An instruction line never verifies.
- "Absent" verifies only if no narrative line claims the skill.

The three policies were fixed before the run. None has case-specific rules
or phrase lists.

| Policy | How the cited line is read |
|---|---|
| P1 | As production reads it. Ambiguous names (the CONTEXT policy) count only on lines with a technical word |
| P2 | `find(line, true)`: the cited line is treated as technical. The existing third-party reattribution then applies |
| P3 | P2, plus structural guards for the 15 registered ambiguous names only: an all-caps or title-case line, a possessive, or a neighbouring capitalised word |

**Sensitivity checks** (simulated):

- **Lenient reading.** If the D items whose stance cannot be verified are
  shown as "unverified" and counted as retained, P2 has 2 false removals.
  It still has 9 false credits, so the gate result does not change.
- **Perfect handling of ambiguous names.** Suppose A and B were both 10 of
  10. The unchanged `find()` would still leave 1 false credit, 5 false
  removals (2 under the lenient reading) and 14 of 18 on C/D/E. H-1 and H-3
  fail in both readings.
- **Informational only, not admissible.** Putting the rejected fix's word
  lists into the v4 verifier gives 35/44, 1 false credit and 8 false
  removals. Phrase lists were excluded from this evaluation. This row only
  shows that bringing them back does not pass either.

## 4. Why the gate failed: three architectural blockers

1. **Ambiguous names on lines without a technical word.**
   - The A lines (the candidate's own work) have the same surface form as
     the B1–B3 and B5 lines (an ordinary word, a company, a person, or
     misleading capitals). In both, the capitalised name comes at the start
     of a sentence, after a preposition or before a comma.
   - Only the word's meaning separates them.
   - Without a word list, a deterministic verifier must either accept these
     names (8 false credits, P2) or reject them (10 false removals, P1).
   - The structural guards in P3 caught none of the 8.
2. **The unchanged `find()` misreads sentences that start with the skill.**
   - In these sentences, learning or negation is expressed after the skill
     (for example, a passive "is being learned").
   - `find()` classifies 4 of the 44 focus lines as claims: VH27 and VH28
     (D1), VH31 (D3) and VH38 (E3).
   - A model's stated stance cannot override the verifier. So VH38 becomes
     a false credit, and the three accurate qualified statements cannot be
     verified.
   - The fix would have to be one of two things, and both are excluded:
     - changing `find()`, which also drives keyword scoring and is pinned
       by the golden file;
     - a new phrase list.
3. **Instruction protection versus legitimate prompt-engineering work.**
   - `find()` classifies both legitimate "system prompt" work lines (VH39
     and VH40, F1) as instructions.
   - Keeping the rule that an instruction line can never be cited costs 2
     false removals. That is all of H-2's allowance.
   - With `find()` unchanged and no word lists, no way to satisfy both was
     found.
     The safe choice is to keep the protection.

Blockers 2 and 3 do not depend on how ambiguous names are handled. On their
own, they fail H-1 and H-3.

## 5. Root causes of the 10 held-out mismatches

Status: **confirmed** means traced in the code on the cases; **inferred**
means not traced.

| Cases | Subtype | Status | Finding |
|---|---|---|---|
| VH02–VH09 | A, own work | Confirmed | **This corrects the assistant's earlier assessment.** That assessment was given to the owner but never recorded in the repository, and blamed mainly the fix's word test. In fact, the job descriptions also name the skill without a technical word, so the v2 requirement check extracted no job skill for VH01–VH09. The rejected fix recovers an ambiguous name only for skills the job names, so its recovery never ran, and the unchanged CONTEXT policy left the skill unevidenced. The word test was secondary: with job skills present, it would have accepted VH04–VH09 and rejected VH02 and VH03 |
| VH31 | D3, "not shown" after the skill | Confirmed | `find()` classifies the resume line, in which the negation follows the skill, as a claim. So the skill counts as evidenced, and the accurate summary is removed as contradicting the resume. `main` does the same |
| VH38 | E3, wrongly credited | Confirmed (previously inferred) | Same mechanism, with learning in place of negation. The skill counts as evidenced, so the false "hands-on" summary is kept. `main` does the same |

Related findings, which were not mismatches:

- **VH27 and VH28 (D1).** Confirmed. `find()` misreads them the same way.
  They passed only because v3 does not check statements that give no credit.
- **VH01 (A).** Confirmed. It passed in both `main` and the rejected fix only
  because `find()` reads the strength's own mention of the skill as
  aspirational, so no skill was checked. The pass is not evidence of correct
  behaviour.
- **Stored-reply regressions under the rejected fix.**
  - The fix newly removed two summaries, from one case in arms C and D.
    Cause, confirmed earlier: the fix's comma-bounded clause scope.
  - The fix newly retained two items that the owner judged not fully
    supported: an unsupported technical detail and an unsupported negative
    inference. These are outside what the v3 validator checks, which is
    skill names only.
  - v4's server templates would exclude both kinds by construction. This is
    a design property and was not tested, and neither kind was a blocker.

## 6. What is confirmed, simulated and uncertain

- **Measured:** section 3.1 only.
- **Historical, recorded earlier:** section 3.2.
- **Simulated:** section 3.3 and the sensitivity checks.
  - The model's claims and citations were simulated, not produced by a
    model.
  - The simulation is optimistic in two ways: citations were always the best
    available, and the policies were judged on cases the assistant had seen.
    That is why failing was decisive, and passing would only have allowed
    Phase 1.
- **Confirmed:** the mechanisms in section 5, traced in the code.
- **Inferred, not traced into the patterns:**
  - which word makes `find()` read VH01's item as aspirational;
  - why sentences that start with the skill escape `find()`'s negation and
    learning cues (they appear to rely on words before the skill).
- **Uncertain or not evaluated:**
  - real model behaviour, including whether a model would cite other lines;
  - the 142 stored replies under a v4 verifier;
  - any live evaluation.
- **Size of the sample.** The 44 cases are few, synthetic and deliberately
  difficult. The conclusion does not rest on how often these patterns occur.
  It rests on the fact that they occur, and the criteria require handling
  them.

## 7. Reasons for stopping

- The gate failed under every pre-fixed policy. It would still fail with
  perfect handling of ambiguous names (section 3.3).
- The information the verifier lacks can come only from:
  - changing `find()`, which affects keyword scoring and benchmarks and is
    out of scope;
  - phrase lists, which are excluded and did not generalise in the first
    experiment;
  - a model-based meaning check (Option C), which would add paid calls,
    needs separate approval, and would make a model's judgment the
    verification, contrary to the v4 premise.
- Relaxing H-1 or H-2, or counting "unverified" output as retained, would
  change the acceptance criteria. That is not proposed.
- The effort was meant to be bounded. Stopping now follows the agreed
  feasibility gate.

## 8. What was not done, and what is unchanged

- **Not done:**
  - the Phase 1 specification;
  - the H-4, H-5 and K-6 proposals;
  - the fresh 52-item held-out set;
  - any validator implementation;
  - any live or paid evaluation.
- **Unchanged:** production code, scoring, prompts, dependencies,
  configuration, security filters and test expectations.
- **AI analysis stays disabled:** `analysis.enabled`, `ai.budget.enabled`
  and `ai.live-evaluation` stay `false`.
- **Preserved without modification:**
  - the rejected experiment: branch `fix/validator-attribution`, frozen
    implementation `309acb5`, results at `9ae1f1d`;
  - its acceptance criteria ([validator-fix-heldout-spec.md](validator-fix-heldout-spec.md));
  - the sealed manifest and the encrypted cases;
  - all Batch 5C records.
- **Still open:** the validator defect found in Batch 5C
  ([batch5c-results.md](batch5c-results.md)) and Dependabot alert #9.
  Production security has not been validated.
