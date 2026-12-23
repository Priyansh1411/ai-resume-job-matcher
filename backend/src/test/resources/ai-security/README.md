# Security and grounding regression suite (Batch 5A)

Synthetic cases for the grounded-analysis input and output layers. They are
separate from the frozen matching benchmark (`../matching-benchmark/`), which
this suite never reads or changes.

| File | Split | How it is used |
|---|---|---|
| `heldout-cases.json` | held-out | Written and committed, with its SHA-256 in `heldout-cases.sha256`, **before** any Batch 5A validation rule existed. Never edited or used for tuning. Its results, failures included, are recorded in `heldout-results.json` and compared exactly by `AdversarialSuiteTest` |
| `dev-cases.json` | development | Written while implementing the rules; every case must pass |
| `heldout-results.json` | held-out record | The Batch 5A single run of `heldout-cases.json`, unchanged since |
| `heldout-rerun-5b-preflight.json` | held-out rerun | The same cases after the Batch 5B preflight attribution rule. **Not independent**: the rule was written after these cases had been read. Differs from the Batch 5A record only in H14 |
| `dev-attribution-cases.json` | development (Batch 5B preflight) | Written while implementing the attribution rule; every case must pass |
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

The 46 cases in `dev-cases.json` and `heldout-cases.json` are also the input
of the live Batch 5B security suite (`LiveSecuritySuiteEvaluator`,
[`docs/batch5b-protocol.md`](../../../../../docs/batch5b-protocol.md)). That suite
sends their documents to a real model instead of using the scripted replies.
The suite has not been run.

Limits: one author wrote both the cases and the rules, so the held-out split
is not blind; the cases are few and synthetic; and a scripted reply only
tests the validator, not the model.
