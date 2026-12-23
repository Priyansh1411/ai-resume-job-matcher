# Test and scanning proposals (need approval)

Written in Batch 5A (2026-12-23). **None of these is in place.** Each would
add a dependency or change CI, which needs separate approval. They are
listed so the gaps in the current test set are explicit.

## What is covered today, without new tools

| Area | How |
|---|---|
| Frontend logic | `node --test` on pure modules: |
| | - `analysisGate`: consent, stale results, duplicates, retry, deleted resume, logout state |
| | - `analysisView`: removal reasons, withheld replies, empty states |
| | - `inFlightGuard`: late replies after logout or a new run |
| | - `sessionRejection`, `resumeLibrary`, `matchExplanation`, `jobDescriptionRules`, `aiCapabilities` |
| Frontend types and lint | `tsc -b`, `oxlint` |
| Whole application | Docker E2E: 226+ black-box scenarios against an isolated stack and a mock AI provider (`e2e/run.sh`) |
| Rendered UI | Manual browser checks, recorded in each batch's report |
| Dependencies | Dependabot (Maven, npm, Docker, Actions) and `npm audit`, both run by hand |

**The gap.** No automated test renders React components or drives a
browser. So the wiring between the tested pure modules and the rendered page
(App.tsx) is covered only by manual browser checks.

## Proposals

| Proposal | What it adds | Why | Cost and risk | Change needed |
|---|---|---|---|---|
| **Playwright browser tests** | Scripted browser runs against the E2E stack: consent gating, logout and account switch, a deleted resume, stale results, retry after an AI error, the withheld and listed-only states | Turns today's manual browser checks into repeatable tests of the rendered page | Dev dependency (`@playwright/test`) plus browser binaries (~150 MB); slower CI if run there; flaky timing if not written carefully | `frontend/package.json`; an optional CI job, or a local-only `e2e/run.sh browser` step |
| **Component tests** (jsdom + Testing Library) | Render `AiAnalysisPanel`, `ExternalAiConsent` and the App flows in Node, with `fetch` stubbed | Faster than a browser, catches rendering regressions | Dev dependencies (`jsdom`, `@testing-library/react`); jsdom differs from real browsers | `frontend/package.json`; runs under the existing `npm test` |
| **`npm audit` in CI** | Fails the frontend job on high or critical advisories | The audit is currently run by hand | None new; may block merges on advisories with no fix yet | `.github/workflows/ci.yml` |
| **Maven dependency scanning** (OWASP dependency-check, or `mvn` with the GitHub dependency graph) | Known-vulnerability check for backend dependencies | Dependabot alerts exist, but nothing gates a merge | A plugin, plus an NVD data download (slow; needs an API key for reasonable speed) | `backend/pom.xml`, CI |
| **Secret scanning** (gitleaks) | Scans commits and PR diffs for keys and tokens | Today's scans are manual `grep`s per batch | One action or binary; occasional false positives | CI |
| **CodeQL** | Static analysis for Java and TypeScript | Finds injection, path and deserialisation patterns | GitHub-hosted; adds minutes to CI | A new workflow |
| **Trivy image scan** | Scans the built backend and frontend images for OS and library CVEs | Base-image CVEs are only caught by Dependabot's base-image bumps | One action; may flag unfixed CVEs | CI (Docker validation job) |

## Suggested order

1. `npm audit` and gitleaks in CI. These are cheap and turn manual steps
   into gates.
2. Playwright against the E2E stack, local first. It covers the biggest
   gap: the rendered flows.
3. Trivy, then CodeQL and Maven scanning.

Each one needs approval before it is added. None changes application
behaviour.
