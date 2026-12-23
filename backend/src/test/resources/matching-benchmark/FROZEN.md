# Frozen evaluation data

These files must not be edited. Tests check their SHA-256.

| File | SHA-256 | Frozen | Purpose |
|---|---|---|---|
| `dataset.json` | see `MatchingBenchmarkTest` | Batch 3 | Original dev / held-out benchmark |
| `baseline.json` | see `MatchingBenchmarkTest` | Batch 3 | Original keyword (v1) results |
| `challenge.json` | `216f1616e4a111bf1ce69ac1d1007dffdccabaf8c336959d3bd3841a16b30e64` | 2026-12-23, before any Batch 4 matching rule was written or evaluated | Final evaluation only; never used for tuning |
| `legacy/skill-dictionary-v1.json` | `1c2dd3084838c1ce2bc1d672463225da581124a8bfad3b36f0f74298cd059218` | 2026-12-23 | Byte copy of the v1 production dictionary, so the original scorer stays reproducible |

**Limitation: the challenge set is frozen but not blind.** The same agent
that wrote it then wrote the context-aware rules, knowing its contents. Its
results show how the rules behave on the hard cases it was written to cover
(ambiguous words, negation, third-party mentions, stuffing, abbreviations,
Unicode, injection). They are not an independent estimate of real-world
accuracy.

The original held-out split (J09-J12) was also inspected during Batch 3's
error analysis, so it is "previously inspected", not unseen.
