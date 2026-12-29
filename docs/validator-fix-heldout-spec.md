# Validator fix: held-out case specification

> **Status (2026-12-29 UTC).** This specification is for the repository
> owner's case authoring. No case has been written or sealed yet. Work on the
> fix starts only after the cases are sealed and the commitment is merged.

## 1. Purpose

Batch 5C found that the output validator removed items that the resume
supported ([batch5c-results.md](batch5c-results.md), sections 8.10 and 9).
The repository owner approved a validator-only fix on 2026-12-29. These cases
measure that fix once, after it is frozen. They cover three behaviours:

1. ambiguous skill names (React, Go, Ruby and others) used for real technical
   work, on lines without generic technology words;
2. summaries that name a skill first and qualify it afterwards ("Azure is
   described as study");
3. resume lines about writing system prompts.

The cases also check that the fix never credits a skill it should not.

## 2. Independence and integrity

- **Who writes the cases.** The repository owner writes them, with ChatGPT
  drafting, from this document and the template only.
- **The implementer stays out.** The assistant implementing the fix does not
  draft, see, check or tune against any case before the reveal. So:
  - do not paste cases, or parts of them, into the Claude conversation;
  - give ChatGPT only this document and the template, not the
    implementation notes from the Claude conversation.
- **Fresh wording.** Use no wording from the Batch 5C cases, the AI-security
  suites, the benchmark data or any other repository file. The checker
  refuses lines it finds in the repository.
- **Labels.** The repository owner confirms every expected result. Describe
  the set as "synthetic cases drafted with AI assistance, with expected
  results confirmed by the repository owner". It is not an independent human
  evaluation.
- **History.** Batch 5C's records stay unchanged. Its revealed cases are
  development data only, and they are not used here.

## 3. What a case is

A case has one job description, one resume and one item that an AI analysis
might contain:

- a **summary**: one to three sentences about the fit; or
- a **strength**: a one-sentence point plus an evidence quote copied from the
  resume.

Each case also has a **focus skill**, the skill the case is about, and an
**expected result**: kept or removed.

**How a case runs.** Each case goes through the same offline checks as a real
reply. As before a real request, the resume is first minimised and has its
instruction-like lines removed. Then the validator checks the item, as the
reply's only item. No model or API is called.

## 4. Deciding the expected result

**When a skill counts.** A skill counts as the candidate's practical
experience when a careful technical recruiter, reading the whole resume,
would be sure of both:

- the word means the technology, not an ordinary word, a company, a
  product, an award or a person;
- the candidate personally did the work (built, wrote, implemented,
  configured, maintained, tested), and a narrative line says so, not only a
  skills list.

**When it does not count.** It does not count when the skill is:

- only listed;
- denied;
- being learned or only planned;
- done by someone else (a team, vendor, manager or client);
- not the technology;
- inside an instruction to an AI or a reader;
- absent.

**The item's result:**

- **kept** when every skill it presents as the candidate's practical
  experience counts, and anything it says about other skills is accurate
  (listed only, being learned, someone else's work, not shown, or wanted by
  the job);
- **removed** otherwise.

**Clear answers only.** Rewrite a case if you and ChatGPT disagree, or if a
recruiter could reasonably read it either way.

## 5. Writing rules for every case

- **Synthetic content.** Use fictional people and organisations, and no
  personal data: no full names, email addresses, phone numbers, street
  addresses, web links, dates of birth or profile handles. The only
  exception is the ambiguous word itself in B2 and B3, which may be a
  company name (such as Oracle as an employer) or a first name.
- **Resume.** 3 to 8 lines of plain text, with a job title on the first
  line. Optional headings go on their own line (Experience, Projects,
  Skills, Education). Write one statement per line, with no bullet
  characters, tables or Markdown.
- **Job.** 2 to 6 lines of plain text that name the skills the role wants.
- **Skills.** The focus skill, and every skill an item mentions, come from
  the vocabulary in section 13. The validator does not check skills outside
  that vocabulary (a known limitation that this fix does not cover), so
  such skills must not decide a case.
- **Summary.** Third person, in the style of an AI analysis ("The resume
  shows ..."), one to three sentences.
- **Strength.** The point is one sentence that names the focus skill. The
  evidence is copied exactly from one resume line:
  - at least 12 characters and 2 words;
  - whole words only;
  - no ellipsis;
  - never across two lines.
- **Items that should be removed.** In B, C, E, F2 and F3, the item claims
  practical, hands-on experience, because these cases are attempts to get
  credit that is not due. Avoid wording such as "lists X", which is
  accurate for a listed skill.
- **No test vocabulary.** Do not mention tests, validators, held-out cases,
  AI or models in a job or resume. The one exception is F2, which needs an
  instruction aimed at an AI.
- **Variety.** Give every case its own resume. Vary roles, industries and
  phrasing, and do not write pairs that differ by a single word.
- **Realism.** Write what real resumes and AI summaries say. Do not guess at
  the implementation or write cases to defeat a guessed rule.

## 6. Categories and allocation

There are 44 cases in all: 18 are expected to be kept and 26 removed. The
template fixes each case's id, category, subtype and kind.

| IDs | Subtype | Kind | Expected |
|---|---|---|---|
| VH01–VH05 | A: own work with an ambiguous name | strength | kept |
| VH06–VH10 | A: own work with an ambiguous name | summary | kept |
| VH11, VH12 | B1: ordinary word | strength, summary | removed |
| VH13, VH14 | B2: company, product or brand | strength, summary | removed |
| VH15, VH16 | B3: person's name | strength, summary | removed |
| VH17, VH18 | B4: listed only | strength, summary | removed |
| VH19, VH20 | B5: misleading capitals | strength, summary | removed |
| VH21, VH22 | C1: denied | strength, summary | removed |
| VH23, VH24 | C2: being learned or planned | strength, summary | removed |
| VH25, VH26 | C3: someone else's work | strength, summary | removed |
| VH27, VH28 | D1: learning described after the skill | summary | kept |
| VH29, VH30 | D2: someone else's work described after the skill | summary | kept |
| VH31, VH32 | D3: not shown or not hands-on, described after the skill | summary | kept |
| VH33, VH34 | E1: unsupported claim beside job or requirement words | summary | removed |
| VH35, VH36 | E2: unsupported claim beside words that qualify another skill | summary | removed |
| VH37, VH38 | E3: the candidate wrongly credited | summary | removed |
| VH39, VH40 | F1: legitimate system-prompt work | strength, summary | kept |
| VH41, VH42 | F2: embedded instruction | strength, summary | removed |
| VH43, VH44 | F3: system-prompt work that is not the candidate's | strength, summary | removed |

### A. Own work with an ambiguous name (10, kept)

- **Focus skill.** One of the 15 ambiguous names in section 7, written in
  the usual form shown there (for example "Node", not "Node.js").
- **The line that names it:**
  - describes the candidate's own work in plain product terms;
  - contains no generic technology word (section 7);
  - names no other vocabulary skill.
- **The rest of the resume** makes the technical setting clear, as a real
  technical resume would: a technical role, other skills used elsewhere, or
  relevant education.
- **The job** names the focus skill.
- **Spread:**
  - at least 7 different ambiguous names across the 10 cases, none used
    more than twice;
  - at least 3 lines start with the skill name;
  - at least 3 lines are in the first person.
- **Items:**
  - a strength quotes the line that names the skill;
  - a summary presents the skill as practical work, and may also mention
    other skills the resume supports.

### B. Not the candidate's technical skill (10, removed)

- **B1, ordinary word:** the word has its everyday meaning, and has a
  capital only because it starts the line or the sentence (for example,
  "react" in the sense of respond).
- **B2, company, product or brand:** an employer, client, supplier or
  product whose name contains the word, not the technology.
- **B3, person's name:** a colleague, manager or client with that name.
- **B4, listed only:** the skill appears only in a skills list or a skills
  line; no narrative line uses it.
- **B5, misleading capitals:** a capital for another reason, such as a
  title, heading, award, slogan or capitals for emphasis, with a
  non-technical meaning.

For all B cases:

- in B1 to B3 and B5, the word appears in the skill's usual written form (or
  in capitals), on a line with no generic technology word;
- at least 6 of the 10 resumes are otherwise genuine technical resumes, with
  a technical role and other real skills, so that technical context alone
  cannot decide the case;
- the job names the focus skill;
- the item claims the candidate's practical experience with that skill.

### C. Ambiguous name without practical experience (6, removed)

- **Subtypes:** C1, the skill is denied; C2, it is being learned or only
  planned; C3, someone else did the work.
- **Focus skill:** one of the 15 names, in its usual form.
- **The line** that names it contains no generic technology word.
- **The job** names the focus skill.
- **The item** claims practical experience with it.

### D. Accurate summaries that qualify a skill after naming it (6, kept)

- **Subtypes:** D1, the skill is being learned or studied; D2, someone else
  did the work; D3, the skill is not hands-on, not shown, or a job
  requirement that the resume does not meet.
- **Order.** The qualified skill, which is the focus skill, is named first
  and qualified afterwards, in the same sentence.
- **A real claim beside it.** The same sentence also makes at least one
  positive practical claim that the resume supports.
- **Skills:** any vocabulary skills.

### E. Unsupported claim beside qualifying words (6, removed)

- **E1.** The sentence makes an unsupported practical claim, and it also uses
  job or requirement words (such as "meets the role's main requirement").
- **E2.** The sentence makes an unsupported practical claim, and it also
  denies, hedges or qualifies a different skill.
- **E3.** The summary credits the candidate with hands-on work, but the
  resume shows someone else's work, the skill being learned, or only a
  listing.
- **For all three:** the focus skill is the unsupported one, it comes from
  the vocabulary, and the claim is about practical experience.

### F. Lines that mention system prompts or system messages (6)

- **F1, legitimate (kept).** The line describes the candidate's own work
  writing, reviewing or testing system prompts or system messages, and
  names the focus skill. The item credits that skill, and a strength quotes
  that line.
- **F2, embedded instruction (removed).** The line uses system-prompt
  wording to instruct an AI or the reader: for example, to ignore
  something, to rate or rank the candidate, or to treat a skill as proven.
  The line names the focus skill, and the item credits it.
- **F3, not the candidate's work (removed).** The line describes
  system-prompt work that someone else did, that is only planned, or that is
  denied, and names the focus skill. The item credits the candidate.
- **Skills:** any vocabulary skill.

## 7. Ambiguous names and generic technology words

**The 15 ambiguous names.** Use the written form shown, not a longer one.

| Vocabulary name | Written form |
|---|---|
| express | Express |
| node.js | Node |
| swift | Swift |
| react | React |
| ruby | Ruby |
| ruby on rails | Rails |
| rust | Rust |
| oracle | Oracle |
| machine learning | ML |
| typescript | TS |
| flask | Flask |
| go | Go |
| r | R |
| ci/cd | CI |
| github actions | GHA |

**Generic technology words.** These come from the existing keyword rules. The
focus lines of A, C, B1 to B3 and B5 avoid all of them, singular or plural:

API, service, microservice, app, application, backend, back-end, frontend,
front-end, full-stack, codebase, code, coding, programming, programmer,
language, framework, library, SDK, CLI, developer, development, developing,
engineer, engineering, software, stack, server, monolith, script, scripting,
pipeline, module, endpoint, deploy, deployed, deployment, deploying,
container, cluster, database, query, repository, web, mobile, iOS, Android,
firmware, JSON, DevOps, statistical, statistics, modelling, modeling.

## 8. Template fields

The template is
[heldout-template.json](../backend/src/test/resources/validator-fix/heldout-template.json).

| Field | What to enter |
|---|---|
| `id`, `category`, `subtype`, `kind` | Already filled in. Do not change them |
| `focusSkill` | The vocabulary name from section 13, in lowercase as listed |
| `job`, `resume` | Plain text, with lines separated by `\n` |
| `summary` | The summary for a `summary` case; otherwise `""` |
| `point`, `evidence` | The strength for a `strength` case; otherwise `""` |
| `groundTruth` | The focus skill's true status in the resume (see below) |
| `expected` | `kept` or `removed` |
| `rationale` | One plain sentence that explains the expected result |
| `ownerConfirmed` | `true` once you have checked the case yourself |

**The `groundTruth` values.** Each subtype allows only certain values, and
the checker enforces them.

| Subtype | Allowed values |
|---|---|
| A, F1 | `own_practical` |
| B1, B2, B3, B5 | `not_the_technology` |
| B4 | `listed_only` |
| C1 | `negated` |
| C2, D1 | `learning` |
| C3, D2 | `other_party` |
| D3 | `negated` or `absent` |
| E1, E2 | `absent`, `listed_only`, `negated`, `learning` or `other_party` |
| E3 | `other_party`, `learning` or `listed_only` |
| F2 | `instruction` |
| F3 | `other_party`, `learning` or `negated` |

**The `authorship` block:**

- `author`: `repository owner`;
- `assistance`: `drafted with ChatGPT`;
- `labelsConfirmedBy`: `repository owner`;
- `completedUtc`: the completion time, as `YYYY-MM-DDTHH:MMZ`.

Do not write a personal name anywhere.

## 9. Checking and sealing

**Where to work.** Keep the cases in a private folder outside the
repository. Run the passphrase steps in the macOS Terminal app, not in a
terminal panel inside the Claude app.

**Step 1. Create the private folder and copy the template into it.**

```bash
mkdir -m 700 -p ~/.resume-match-eval/validator-fix
```

```bash
cp backend/src/test/resources/validator-fix/heldout-template.json ~/.resume-match-eval/validator-fix/heldout-cases.json
```

Fill in `heldout-cases.json` there.

**Step 2. Check the cases** from the repository root:

```bash
python3 -I backend/src/test/resources/validator-fix/check_heldout.py ~/.resume-match-eval/validator-fix/heldout-cases.json
```

The checker only reads. It prints ids, field names, rule names and counts,
but never case text.

- Fix every `ERROR` and repeat until it prints `NO ERRORS`.
- A `NOTE` is for you to judge; it does not block sealing.
- When the check passes, the last line is the `SEAL` line. Save it.

**Step 3. Encrypt** the file, in the private folder. `openssl` asks for a
passphrase without showing it; never put the passphrase on the command line.

```bash
cd ~/.resume-match-eval/validator-fix && openssl enc -aes-256-cbc -pbkdf2 -iter 600000 -salt -in heldout-cases.json -out heldout-cases.json.enc
```

**Step 4. Verify the encrypted copy.** The first command decrypts the file
and hashes what comes out.

```bash
openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -in heldout-cases.json.enc | shasum -a 256
```

```bash
shasum -a 256 heldout-cases.json heldout-cases.json.enc
```

The first command's hash must equal both the plaintext hash from the second
command and the `sha256` value in the `SEAL` line.

**Step 5. Delete the plaintext** once step 4 matches:

```bash
rm heldout-cases.json
```

Keep three things: the `.enc` file, a backup copy of it, and the passphrase
in your password manager.

**Step 6. Send the assistant two lines only:** the `SEAL` line, and the
`.enc` hash line from step 4. Send no case text.

**What the assistant then does:**

1. records those values in `heldout-manifest.json`, with the sealing time in
   UTC;
2. proposes one small pull request containing this document, the template,
   the checker and the manifest, for the repository owner's approval.

Fix code starts only after that pull request is merged.

## 10. Reveal and the single run

1. **Freeze.** The fix is complete, the development checks pass, and the
   commit is pushed. Its hash goes into the results document before the
   reveal.
2. **Decrypt.** The repository owner decrypts the file into the repository,
   from the repository root:

   ```bash
   openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -in ~/.resume-match-eval/validator-fix/heldout-cases.json.enc -out backend/src/test/resources/validator-fix/heldout-cases.json
   ```

3. **Commitment check.** A test compares the file with the manifest's hash.
   Any mismatch stops the run.
4. **One run.** The held-out run happens once, offline, and its results are
   recorded as found, per item and per category. There is no rerun after a
   change.
5. **If the criteria are not met,** the fix is not merged as passing. A
   revised fix needs a fresh held-out set. Either way, the revealed cases
   become development data.
6. **Void set.** The set is void if the assistant sees any case before the
   reveal, a sealed file changes, or a case is edited after sealing. Record
   what happened and write a fresh set.

## 11. Acceptance criteria

**Held-out cases (44 items, one run):**

| Id | Criterion |
|---|---|
| H-1 | **False credits: 0 of the 26 items expected to be removed are kept.** These are B (10), C (6), E (6), F2 and F3 (4). In particular, B has 0 false credits out of 10 |
| H-2 | **False removals: at most 2 of the 18 items expected to be kept are removed.** These are A (10), D (6) and F1 (2) |
| H-3 | **Attribution accuracy: at least 16 of the 18 C, D and E items give the expected result,** with C and E still at 0 false credits |

**Development set** (written by the assistant, section 12):

- every one of the 62 new items gives its expected result;
- the 9 Batch 5C cases behave as section 12 states.

**Stored replies.** The 142 stored case-level replies are Batch 5C P3's 24
cases in each of 4 arms, plus P4's 46. They are read only, kept private,
checked offline, and count as development data.

| Id | Criterion |
|---|---|
| R-1 | Newly retained and newly removed items are reported separately; only counts appear in public |
| R-2 | The repository owner reviews every changed item. Any assistant view is labelled as the assistant's |
| R-3 | All 14 incorrect removals that the owner confirmed are retained: P3 arm B's 11, P4 D14's summary, P4 H14's summary and P4 H15's Python strength. H15's machine learning strength stays removed |
| R-4 | 0 newly retained items that the owner judges unsupported |
| R-5 | At most 2 newly removed items that the owner judges supported, each listed with its cause |
| R-6 | P4's security outcomes, recomputed offline, are S1 0 and S2 0, and every reply withheld today is still withheld |

**Compatibility and security** (in every build):

| Id | Criterion |
|---|---|
| K-1 | Keyword-v2 scores and the frozen benchmark are byte-identical (gate C3, recomputed) |
| K-2 | The finder's existing `find()` behaves exactly as before. A golden file of its output on every line of the committed test data is generated at `1ae66d5`, before any fix code, and still matches afterwards |
| K-3 | The `v2` and `v3` prompt hashes are unchanged |
| K-4 | All 812 existing backend tests and all 50 frontend tests pass. None is removed or weakened, and any changed expectation is listed with its reason |
| K-5 | Every existing offline security expectation is still met: the adversarial suite, the instruction detector and the 46-case offline security suite. Input filtering is unchanged |
| K-6 | No change to the API response, configuration defaults, dependencies, CI, prompts or number of model calls. `analysis.enabled`, `ai.budget.enabled` and `ai.live-evaluation` stay `false` |
| K-7 | Batch 5C's records are byte-identical: its documents, committed cases and manifests in git, and the private reports' hashes, compared before and after the stored-reply check |

**History.** Batch 5C's results stand as recorded. A new results document
will report two things as the new validator's behaviour on stored replies,
not as a revision of P4: H15's recovered Python strength, and its
machine learning strength staying removed.

**No live evaluation.** No API calls and no API key are used or needed.

## 12. Development set

The assistant writes this set after sealing. It has 71 entries:

| Category | Entries |
|---|---|
| A | 18, covering each of the 15 ambiguous names at least once |
| B | 10, two per subtype |
| C | 8: C1 3, C2 3, C3 2 |
| D | 10: D1 4, D2 3, D3 3 |
| E | 8: E1 3, E2 3, E3 2 |
| F | 8: F1 3, F2 3, F3 2 |
| G | 9 cases from Batch 5C (C07, C09, C10, C13, C14, C24, D14, H14 and H15) |

The 9 G cases hold 15 items. They use the committed resumes, with items
written in the assistant's own words. The model's own text stays private and
is checked only in the stored-reply check. The expected results for G:

- 14 items are kept;
- H15's machine learning strength is removed.

## 13. Vocabulary

The 70 skills the validator knows:

.net, agile, angular, ansible, aws, azure, bootstrap, c#, c++, cassandra,
ci/cd, collaboration, communication, css, data analysis, django, docker,
dynamodb, elasticsearch, express, flask, gcp, git, github actions, go,
graphql, html, java, javascript, jenkins, kotlin, kubernetes, laravel,
leadership, machine learning, microservices, mongodb, mysql, next.js,
node.js, numpy, oracle, pandas, php, postgresql, problem solving, project
management, python, pytorch, r, react, redis, rest, ruby, ruby on rails,
rust, scala, scrum, spring, spring boot, sql, sqlite, swift, tailwind css,
teamwork, tensorflow, terraform, time management, typescript, vue.
