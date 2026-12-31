# AI-Powered Resume & Job Matcher

## Overview

This project is a beginner-friendly application that helps job seekers understand how well their resume matches a specific job description. You upload your resume and paste in a job description, and the app compares the two to show you how good the match is and what you could improve.

## Main Goal

The main goal of this application is to help users quickly see how well their resume fits a job posting by identifying matching skills, missing skills, and giving suggestions on how to improve their resume for that specific job.

## Planned Technologies

- Java 21
- Spring Boot
- MySQL
- OCI Generative AI
- React
- TypeScript
- Maven
- Docker
- GitHub Actions

## Planned Workflow

1. Upload a resume
2. Enter a job description
3. Extract skills from both the resume and the job description
4. Calculate a compatibility score
5. Display matched skills
6. Display missing skills
7. Show improvement suggestions

## Project Status

This project is currently in development. Features and structure are subject to change.

## Documentation

- [Deployment](docs/deployment.md): configuration, the trusted proxy, security headers, rate limits, upload limits, the public demo mode, logout and token revocation, and the pre-deployment checklist
- [Resume data](docs/privacy.md): what is processed, kept and deleted, the public demo's seven-day retention, logs and backups, and known gaps
- [Matching](docs/matching-benchmark.md): how resumes are scored, what the scores mean, and the offline benchmark
- [External AI safeguards](docs/ai-safeguards.md): consent, data minimisation, limits, the budget guard, and the opt-in live evaluations
- [Grounded AI analysis](docs/grounded-analysis.md): what the AI is asked for, what the server checks, and what it cannot
- [Evaluation status](docs/evaluation-status.md): what has been measured, what has not, and why the project is not production-ready
- [Live AI evaluation](docs/live-evaluation.md): the Batch 4B runs against a real provider on synthetic data: semantic and hybrid ranking, grounded analysis, cost and limitations
- [AI security](docs/ai-security.md): prompt-injection mitigations, grounding checks and credential handling (Batch 5A), and their limits
- [Model migration](docs/model-migration.md): `gpt-4o-mini` shuts down on 2027-01-14; the recommended replacement, opt-in settings for reasoning models, and the documentation re-check
- [Batch 5B protocol](docs/batch5b-protocol.md): the pre-registered live evaluation of `gpt-6-luna` (run 2026-12-24): steps, budget, stop rules, gates and the owner's checklist
- [Batch 5B results](docs/batch5b-results.md): closed 2026-12-25 as NO-GO for migrating to `gpt-6-luna` (gate A8 failed); the security suite was not run
- [Batch 5C plan](docs/batch5c-plan.md): remediation of the under-crediting found in Batch 5B, in progress; the full 2 × 2 design is kept
- [Batch 5C protocol](docs/batch5c-protocol.md): the pre-registered steps, setup, limits, stop rules and the freeze checkpoint
- [Batch 5C results](docs/batch5c-results.md): P1 passed for both models on 2026-12-25 (4 requests, about USD 0.0005); P2 development tuning complete on 2026-12-26 (66 requests, about USD 0.016); `v3` frozen on 2026-12-27; P3 ran on 2026-12-27 (96 requests, about USD 0.024); arm B passed every P3 gate on the owner's AI-assisted review; P4 ran on 2026-12-27 (27 requests, about USD 0.006) and passes S1–S4 and R on the owner's AI-assisted review; P5 allows proposing `gpt-6-luna` with `v3` in a separate configuration PR (not implemented; AI analysis stays disabled); P6 done and Batch 5C closed on 2026-12-29 (dashboard USD 0.05, ledger estimate USD 0.046094, key revoked)
- [Batch 5C case-authoring guide](docs/batch5c-case-authoring.md): how the held-out cases are recorded, labelled and sealed, with blank templates (all 24 are ChatGPT-generated and AI-labelled)
- [Validator v4 Phase 0 evaluation](docs/validator-v4-phase0-evaluation.md): the structured verified-claims design failed its feasibility gate on 2026-12-29 and was closed without a specification; measured, historical and simulated results kept separate; AI analysis stays disabled
- [Human review](docs/human-review.md): how the AI outputs are reviewed by a person (Batch 4B and the Batch 5B analyses: complete, AI-assisted and owner-confirmed)
- [Test and scanning proposals](docs/testing-proposals.md): browser, component and dependency-scanning tools that need approval
