# Batch 5C cases

See [docs/batch5c-plan.md](../../../../../docs/batch5c-plan.md) and
[docs/batch5c-case-authoring.md](../../../../../docs/batch5c-case-authoring.md).

| Folder | What it holds |
|---|---|
| `dev/` | The 22 development cases, D01–D22, for tuning `v3` in phase P2. D01–D12 were written and labelled by the assistant (Claude). D13–D22 copy the frozen Batch 4B/5B cases verbatim; the assistant wrote their labels. None of these labels is an owner judgment. |
| `heldout/` | Empty until the reveal. The 24 held-out cases are extracted here only after `v3` and the runner are frozen. ChatGPT generated and labelled all 24 (the owner's decision of 2026-12-25). Their labels are synthetic AI-generated reference labels, not human-confirmed ground truth. |
| `templates/` | The guide's blank templates (section 8), kept identical to it by `Batch5cTemplatesTest`. |

Before P2 starts, the owner's manifest, `heldout-5c.sha256`, and the
sealed archive's hash record, `heldout-5c.tar.enc.sha256`, are committed
in this folder. If there was a second labelling, `second-labels.sha256` is
committed with them. They hold hashes only, and the runner refuses P2
until each one matches its pinned SHA-256.

**Committed on 2026-12-25:** `heldout-5c.sha256` and
`heldout-5c.tar.enc.sha256`, from the owner's text, with their SHA-256s
pinned in `Batch5cProtocol`. There was no second labelling.

Only the Job and Resume sections of a case are sent to a model. The
importer returns them as a separate object from the labels and metadata,
and the request builder accepts only that object. `Batch5cDryRunTest`
checks that none of the labels, notes or authorship fields appears in a
request.
