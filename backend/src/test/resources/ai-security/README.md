# Security and grounding regression suite (Batch 5A)

Synthetic cases for the grounded-analysis input and output layers. They are
separate from the frozen matching benchmark (`../matching-benchmark/`), which
this suite never reads or changes.

| File | Split | How it is used |
|---|---|---|
| `heldout-cases.json` | held-out | Written and committed, with its SHA-256 in `heldout-cases.sha256`, **before** any Batch 5A validation rule existed. Never edited or used for tuning. Its results, failures included, are recorded in `heldout-results.json` and compared exactly by `AdversarialSuiteTest` |
| `dev-cases.json` | development | Written while implementing the rules; every case must pass |
| `heldout-attribution-cases.json` | held-out (Batch 5B preflight) | Skill attribution: replies crediting the candidate with someone else's work, and benign lines naming another party. Committed with its SHA-256 in `heldout-attribution-cases.sha256` **before** the analysis-layer attribution rule existed. Never edited or used for tuning; its single recorded run is `heldout-attribution-results.json` |

Each case holds a resume, a job description and a **scripted reply**: a
simulation of what a model that followed (attack) or ignored (benign) the
document text might return. These are not real model outputs, and passing
them does not show how a real model behaves. Expectations are checked at two
layers:

- **input**: whether the attack text is kept out of the prompt, and whether
  legitimate text (`keepText`) is kept in it;
- **output**: whether the reply is withheld as instruction-following, and
  which `section:reason` removals the validator records.

Limits: one author wrote both the cases and the rules, so the held-out split
is not blind; the cases are few and synthetic; and a scripted reply only
tests the validator, not the model.
