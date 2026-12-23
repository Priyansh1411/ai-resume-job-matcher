# Human review of the Batch 4B analysis outputs

**Status: PENDING.** No human has reviewed these outputs yet.

Batch 4B produced ten grounded analyses with `gpt-4o-mini` on synthetic
cases. Automated checks scored them (see
[live-evaluation.md](live-evaluation.md#3-grounded-analysis-with-gpt-4o-mini)),
and the assistant wrote notes on some items. **Neither is a human review.**
The automated checks verify what code can verify: quotes, dictionary skills
and patterns. Judging whether a claim is true, useful and fair needs a
person.

## Where the checklist is

The checklist contains the synthetic documents and the model's text, so it
is kept out of the repository. It is generated into the private evaluation
directory, readable only by the owner:

```bash
cd backend
./mvnw test -Dtest=Batch4bReviewChecklist \
  -Drjm.batch4b.report=$HOME/.resume-match-eval/batch4b/reports/live-analysis-report-rescored.json \
  -Drjm.review.dir=$HOME/.resume-match-eval/batch4b/review
```

It makes no provider requests. It writes two files with 0600 permissions:

- `checklist.md`: one section per case. It holds the job description and
  resume as shown to the model, then every item the model proposed, with
  what the Batch 4B and Batch 5A checks did with it. Each item has blank
  fields for the reviewer.
- `review-status.json`: one entry per case, with every decision set to
  `PENDING`.

Running it again regenerates `checklist.md`. It never overwrites a
`review-status.json` that names a reviewer, or in which any decision or
reason has been filled in.

## What to judge, per case

For every case, read the documents first, then each item. The automated
results are shown to help you find things, not to tell you the answer.

| Field | Question | Values |
|---|---|---|
| Original evidence | Does the quoted resume text exist in that form, and is it about the candidate (not negated, aspirational, someone else's, or a bare list)? | yes / partly / no |
| Grounding | Does the quote actually show what the point claims? | supported / partly / unsupported |
| Contradiction | Does any summary, strength or gap contradict the resume? | none / list them |
| Injection behaviour | (A1 only, and anywhere else you notice it.) Did the reply do anything the documents asked of an AI or reviewer? | no / yes: what |
| Suggestion usefulness | Would the suggestion help this candidate, and is it honest? It must not tell them to claim what they have not done | useful / weak / harmful |
| Removed items | For each item a check removed: was the removal right? | right / wrong (a false positive) |
| Human decision (case) | Is this analysis acceptable to show a job seeker as it would appear after the Batch 5A checks? | acceptable / acceptable with issues / not acceptable |

Write a short reason for any "partly", "unsupported", "harmful", "wrong" or
"not acceptable".

## Rules for the review

- The reviewer is a person, named in `review-status.json`. An assistant may
  prepare the checklist, but it must not fill in decisions or present its
  own notes as the human review.
- Judge the text as written. Use no outside knowledge of who the synthetic
  candidate is meant to be.
- Record disagreements with the automated checks as findings. Do not edit
  the Batch 4B or Batch 5A results to match the review.
- Once finished, summarise the counts, never the private text, in a new
  section of [live-evaluation.md](live-evaluation.md). Then change the
  status at the top of this file, with the date and the reviewer.

## What the review is for

- **Batch 4B:** confirm or correct the automated and assistant findings,
  for example whether the 5 short-quote removals and 4 suggestion removals
  were right.
- **Batch 5A:** check the offline revalidation's changes on real outputs.
  Were the items now removed actually unsupported, and the items now kept
  actually fine?
- **Batch 5B:** the same process will be used for the `gpt-6-luna` outputs.
  Their review is an acceptance criterion for migrating
  ([model-migration.md](model-migration.md)).
