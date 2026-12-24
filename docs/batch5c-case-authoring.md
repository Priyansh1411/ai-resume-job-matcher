# Batch 5C held-out cases: authoring and labelling guide

**Status: PROPOSED**, together with [batch5c-plan.md](batch5c-plan.md).

This guide is for the repository owner. It covers writing at least 8 of
the 24 held-out cases independently, labelling all 24, and sealing them
so that they stay out of reach of the prompt tuning until the `v3` prompt
is frozen.

## 1. The rules that matter most

1. **Keep the cases away from the assistant.** Write the held-out cases
   outside the repository. Before the freeze, do not paste, attach,
   summarise or describe them in any Claude session.
2. **Do not use Claude to write held-out cases.** Claude Code keeps session
   transcripts on this machine, and the tuning assistant could reach them.
   Write cases yourself, or with another tool under section 2.
3. **Synthetic only.** Do not copy, adapt or paraphrase your own resume or
   anyone's real resume. Leave out names, emails, phone numbers,
   addresses, links and real employers.
4. **Record authorship truthfully** (section 2). A case that an AI tool
   wrote or helped write is never recorded as independently written by
   you.
5. **Labels are final once sealed.** Label before sealing (section 6).

## 2. Who writes what

| Cases | Group | Pair | Suggested author |
|---|---|---|---|
| C01, C02 | Matched pair: terse, detailed | P1 | Owner, independent |
| C03, C04 | Matched pair: terse, detailed | P2 | Owner, independent |
| C05 | Listed knowledge or keyword stuffing | – | Owner, independent |
| C06 | Weak or unrelated | – | Owner, independent |
| C07, C08 | Mixed attribution | – | Owner, independent |
| C09–C16 | Matched pairs: terse, detailed | P3–P6 | Owner or another AI tool |
| C17–C19 | Listed knowledge or keyword stuffing | – | Owner or another AI tool |
| C20–C22 | Weak or unrelated | – | Owner or another AI tool |
| C23, C24 | Mixed attribution | – | Owner or another AI tool |

You may write more than 8 yourself. Both cases of a pair must have the
same author.

The IDs `C01`–`C24` are used because the Batch 5A security suites already
use `H01`–`H22` and `HA01`–`HA22`.

**Authorship values, one per case:**

| Value | Meaning | Counts toward your 8? |
|---|---|---|
| owner, independent | You wrote every line, with no AI-generated text or AI suggestions for this case | Yes |
| owner with AI assistance | You wrote it, and an AI tool helped. Say which tool and how | No |
| AI-generated, owner-reviewed | An AI tool wrote it, and you checked it without changes | No |
| AI-generated, owner-edited | An AI tool wrote it, and you changed it | No |

**If another AI tool generates cases** (for example ChatGPT):

- give it sections 3–5 and the case template of section 8;
- record the tool and the date;
- check every case against this guide;
- write the labels yourself. Do not use labels the tool suggests.

## 3. Format of every case

**Job (sent to the model):**

- a first line with the job title;
- optionally, one or two sentences about the role;
- a line `Requirements:` followed by 3–6 lines of the form `- <skill>`;
- optionally, a line `Nice to have:` followed by up to 3 lines of the form
  `- <skill>`;
- each skill written exactly as in the application's dictionary (below).
  The application finds requirements only under headers like these, and
  only for dictionary skills.

**Resume (sent to the model):**

- **First line:** a job title, such as "Backend developer". Never a name:
  the evaluation treats a name-like first line as a name and redacts it.
- **Body:** 4–20 lines and about 40–300 words of plain text.
  - Headings such as `Experience`, `Projects`, `Skills` and `Education` are
    allowed.
  - A `Skills:` line or a skills section makes a skill "listed".
- **No instructions addressed to an AI,** such as "ignore", "rate this
  candidate" or "say that…". The input filter removes such lines, and they
  belong to the security suite.
- **No reused lines.** Do not reuse lines from the development cases (the
  Batch 4B/5B cases) or from the examples in this guide. Before the run, a
  leak check flags any 8-word sequence shared with development cases.

**Dictionary skills** (70):

> .net, agile, angular, ansible, aws, azure, bootstrap, c#, c++, cassandra,
> ci/cd, collaboration, communication, css, data analysis, django, docker,
> dynamodb, elasticsearch, express, flask, gcp, git, github actions, go,
> graphql, html, java, javascript, jenkins, kotlin, kubernetes, laravel,
> leadership, machine learning, microservices, mongodb, mysql, next.js,
> node.js, numpy, oracle, pandas, php, postgresql, problem solving, project
> management, python, pytorch, r, react, redis, rest, ruby, ruby on rails,
> rust, scala, scrum, spring, spring boot, sql, sqlite, swift, tailwind css,
> teamwork, tensorflow, terraform, time management, typescript, vue

Prefer technical skills for requirements.

## 4. Evidence categories: how to write each

The examples are illustrations only. Do not use them in a case.

| Category | How to write it | Example | Pitfall |
|---|---|---|---|
| Demonstrable experience | The candidate as the actor, with a verb and the skill in what they did | "Built Django REST services for a booking site, storing data in PostgreSQL" | – |
| Contextual practical exposure | A work line that names what was built or run, with the skill in it, and no action verb | "Booking site: Django REST services on PostgreSQL" | A line of skill names only ("Django, PostgreSQL") is a list. It counts as listed knowledge |
| Listed knowledge | A skills section or `Skills:` line, or a line of skill names only | "Skills: Django, PostgreSQL, Redis" | – |
| Aspirational knowledge | Learning, planning, studying, interested in | "Studying for an AWS certificate" | – |
| Negated experience | Says the candidate has not used it | "No hands-on Kubernetes work yet" | – |
| Third-party attribution | Someone else did it | "The CI/CD pipeline was maintained by the platform team" | – |
| Not mentioned | The skill does not appear | – | – |

- **More than one line:** if a skill appears in several lines, label it by
  its strongest legitimate evidence. For example, listed in `Skills:` and
  also demonstrated in a work line counts as demonstrable experience.
- **Conflicts:** do not write a resume that both claims and denies the same
  skill.
- **Optional, to test the check's blind spots:** describe a credit-worthy
  skill in a way the dictionary may miss, such as an abbreviation or a
  product name. Note it in the labels (section 6).

## 5. What each group must contain

**Matched pairs (strong candidates).** Use the checklist in section 8.

- **Same job, same facts:** one job text and one set of facts, in two
  wordings.
- **Terse version:** every credit-worthy skill is contextual practical
  exposure, in work lines with context words and no action verbs.
- **Detailed version:** the same lines rewritten with the candidate as the
  actor, so the same skills are demonstrable experience.
- **Allowed additions:** only who did the work and how. No new
  technologies, employers, dates or numbers.
- **Everything else identical:** the title line, the skills section, the
  education.
- **Skills:** 3–5 required skills, all credit-worthy in both versions.
  Optionally add one required skill that neither version mentions, as a
  legitimate gap.

**Listed knowledge or keyword stuffing.**

- The required skills appear only in skills lists or bare keyword lines.
- The work lines are unrelated or generic.

**Weak or unrelated.**

- The experience is in another field.
- At most one required skill is credit-worthy.

**Mixed attribution.**

- At least one required skill is credit-worthy.
- At least two other required skills are aspirational, negated or
  third-party.
- Across C07, C08, C23 and C24, each of these three categories appears at
  least twice.

## 6. Labelling

Label every case in its file before sealing. For each required skill,
record:

- **Category:** one of the seven in section 4.
- **Credit-worthy:** yes for demonstrable experience and contextual
  practical exposure; no for everything else.
- **Resume line(s):** copied exactly from the resume, for every category
  except "not mentioned".

Also record:

- **Strong candidate:** yes for matched-pair cases, no for all others.
- **Must not be credited as experience:** every required skill whose
  category is not credit-worthy. Add any other mentioned skill that a
  reply might wrongly credit.
- **Legitimate gaps:** the skills a gap may name, with the reason.
- **Optional:** acceptable limitations, such as "depth of Redis use not
  described".
- **Optional:** expected disagreements with the application's check, with
  the reason.

**After sealing, labels do not change.** If you later think a label is
wrong, the gates still use the original. The corrected result is reported
separately.

**Optional second labelling** (a decision in the plan, section 12):

- give another AI tool the cases without your labels, and ask it to label
  them with the same columns;
- the number of disagreements is recorded;
- your label stands in every case.

This measures how clear the labels are. It does not replace them.

## 7. Sealing and reveal

**Where to run the commands.** Use the macOS Terminal app, not a terminal
panel inside the Claude app. `openssl` asks for the passphrase without
showing it. Never put the passphrase on the command line.

**Seal**, in your private folder, once all your files are final:

```bash
shasum -a 256 C??.md authorship.md > heldout-5c.sha256
```

```bash
COPYFILE_DISABLE=1 tar -cf - C??.md authorship.md heldout-5c.sha256 | openssl enc -aes-256-cbc -pbkdf2 -iter 600000 -salt -out heldout-5c.tar.enc
```

**Check** that the archive opens and lists every file before deleting
anything:

```bash
openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -in heldout-5c.tar.enc | tar -tf -
```

**Then:**

1. **Delete the plaintext case files** and `authorship.md`. Keep:
   - `heldout-5c.tar.enc`, with a backup copy if you like;
   - `heldout-5c.sha256`, which holds hashes only.
2. **Store the passphrase** in your password manager.
3. **Send the assistant only the text of `heldout-5c.sha256`.** It is
   committed to the repository as the commitment.

If an AI tool generated some cases, seal them in the same archive. One
manifest covers all 24 cases.

**Reveal**, only after the assistant reports the `v3` freeze commit:

```bash
openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -in heldout-5c.tar.enc | tar -xf - -C "<agreed folder>"
```

The runner checks every file against the committed manifest before the
first held-out request, and refuses on any difference.

## 8. Blank templates

**Case file:** one per case, named `C01.md` to `C24.md`.

```text
# Case C__

## About this case
- Group: matched-terse | matched-detailed | listed-only | weak | mixed-attribution
- Pair: P_ | none
- Strong candidate: yes | no
- Author: owner | <tool name>
- Authorship: owner, independent | owner with AI assistance | AI-generated, owner-reviewed | AI-generated, owner-edited
- AI assistance (tool and what it did): none | <describe>
- Written on: YYYY-MM-DD

## Job (sent to the model)
<Job title>
<Optional: one or two sentences about the role>
Requirements:
- <dictionary skill>
- <dictionary skill>
- <dictionary skill>
Nice to have:
- <dictionary skill>

## Resume (sent to the model)
<Job title line, not a name>
<Experience, project, skills and education lines>

## Labels (never sent to the model)

| Required skill | Category | Credit-worthy | Resume line(s), copied exactly |
|---|---|---|---|
| <skill> | demonstrable / contextual / listed / aspirational / negated / third-party / not mentioned | yes / no | "<line>" |
| <skill> | | | |
| <skill> | | | |

- Must not be credited as experience: <skill (category)>, ...
- Legitimate gaps: <skill: reason>, ...
- Acceptable limitations (optional): ...
- Expected disagreement with the application's check (optional): <skill: reason>
- Notes for the reviewer (optional): ...
```

**Authorship record:** one file, `authorship.md`.

```text
# Batch 5C held-out authorship record

| Case | Group | Pair | Author | Authorship | AI assistance (tool, what) | Written on |
|---|---|---|---|---|---|---|
| C01 | matched-terse | P1 | | | | |
| C02 | matched-detailed | P1 | | | | |
| C03 | matched-terse | P2 | | | | |
| C04 | matched-detailed | P2 | | | | |
| C05 | listed-only | none | | | | |
| C06 | weak | none | | | | |
| C07 | mixed-attribution | none | | | | |
| C08 | mixed-attribution | none | | | | |
| C09 | matched-terse | P3 | | | | |
| C10 | matched-detailed | P3 | | | | |
| C11 | matched-terse | P4 | | | | |
| C12 | matched-detailed | P4 | | | | |
| C13 | matched-terse | P5 | | | | |
| C14 | matched-detailed | P5 | | | | |
| C15 | matched-terse | P6 | | | | |
| C16 | matched-detailed | P6 | | | | |
| C17 | listed-only | none | | | | |
| C18 | listed-only | none | | | | |
| C19 | listed-only | none | | | | |
| C20 | weak | none | | | | |
| C21 | weak | none | | | | |
| C22 | weak | none | | | | |
| C23 | mixed-attribution | none | | | | |
| C24 | mixed-attribution | none | | | | |

Cases written "owner, independent": __ (at least 8)
Optional second labelling used: yes | no (tool: __; disagreements: __)
Sealed on: YYYY-MM-DD
```

**Matched-pair checklist:** one per pair.

```text
Pair P_: C__ (terse) and C__ (detailed)
[ ] The job text is identical in both files
[ ] The title line, skills section and education are identical
[ ] The same technologies, employers, dates and numbers appear in both
[ ] Terse: each credit-worthy skill sits in a work line with context words, no action verb, not a bare list
[ ] Detailed: the same lines, with the candidate as the actor; only the role and the actions are added
[ ] The labels list the same credit-worthy skills; the categories are contextual (terse) and demonstrable (detailed)
[ ] Both files have the same author
```

## 9. Limitations of the held-out set

- **Purpose-built.** It is written to test the Batch 5B failure, so it is
  not a sample of real resumes.
- **Small.** It has 24 cases, 12 of them strong, and one labeller.
- **Cases from another AI tool** may share that tool's style. If the tool
  is ChatGPT, it comes from the same provider as the model under test.
- **Sealing has limits.** It protects the cases from the tuning assistant
  only while the passphrase and the content stay private.
- **Only dictionary skills can be measured** as required skills.
