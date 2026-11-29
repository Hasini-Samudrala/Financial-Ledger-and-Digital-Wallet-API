# Stage Review Notes

This file separates the **Official SDLC Stages** (from `SDLC_and_Workflow.pdf` §7)
from the **Implementation Milestones** (from `docs/development-plan.md`).

> **Scope note:** Local code, test, and CI script verification is recorded only from
> observed runs; GitHub Actions PR execution, GitHub Issues linking, and Stage 4 live
> demonstrations remain **Pending** until executed by the team.

---

## Part 1 — Official SDLC Stage Reviews (`SDLC_and_Workflow.pdf` §7)

### SDLC Stage 1 — Requirements (`Complete — Local`)
- **Scope:** SRS v1.3 (`FR`, `NFR`, `SK`), Second Brain PARA vault (`index.md`, `log.md`), `brain-ingest` + research notes, `AGENTS.md`, repository & CI skeleton.
- **What worked:** SRS v1.3 established clear requirement IDs (`FR-1`–`FR-5`, `NFR-1`–`NFR-7`, `BR-1`–`BR-5`), and the distilled research notes provided concrete technical grounding.
- **What did not work:** Initial `brain-refine`, `brain-query`, and `local-check` skills lacked YAML frontmatter, `sqlite-acid-transactions-final.md` had a leading blank line before `---`, `brain-ingest` lacked a distilled note citation (`SB-3`), and several research notes contained broken `sqlite-acid-transactions` wikilinks.
- **What changed / improved:** Fixed Skill frontmatter, corrected broken wikilinks to `[[sqlite-acid-transactions-final]]`, removed the leading blank line in `sqlite-acid-transactions-final.md`, added `[[api-key-authentication]]` citation to `brain-ingest`, and created root `AGENTS.md`.

### SDLC Stage 2 — Design (`Complete — Local`)
- **Scope:** Architecture & design docs (`docs/architecture.md`, `docs/design/*.md`), ER & sequence diagrams, ADRs (`ADR-001`–`ADR-006`), `brain-refine`, `brain-query`, `local-check`.
- **What worked:** Resolving all 5 blocking ADRs (`ADR-002`–`ADR-006`) before coding eliminated schema and contract ambiguity (`user_id` lookup, `BEGIN IMMEDIATE` `autoCommit=true` sequence, canonical binary encoding, `INR`/`USD` scale 2, JSON contracts).
- **What did not work:** Early drafts had a 4-column `users` conflict (`api_key_id`), `422` vs `409` status mismatch for insufficient funds, `ADR-004` checkpoint column mismatch (`checkpoint_value`/`GLOBAL`), `ADR-006` path mismatches, `ADR-002` lacking a Brain research citation after removing nonexistent links (`DEF-07`), `architecture.md` class-name drift after coding, and `sqlite-jdbc:3.50.3.0` WAL-reset exposure.
- **What changed / improved:** Upgraded `sqlite-jdbc` to `3.51.3.0`, aligned all schemas/paths/status codes, added `brain/resources/api-key-authentication.md` and cited it in `ADR-002`, and updated `docs/architecture.md` to match implemented controller/service/repository names and `200` funding response.

### SDLC Stage 3 — Testing and CI (`Local Verification Complete; GitHub Actions PR Run Pending`)
- **Scope:** Continuous testing and CI plan/results, product skill (`simulate-transfer`) with test results, defect log (`DEF-01`–`DEF-10`) with regression tests, and stage review notes.
- **What worked:**
  - Automated JUnit 5 suite grew to **41 passing tests at the last recorded run** (0 failures, 0 errors, 0 skipped; surefire reports, 2026-11-28), plus 2 tests added in the final audit pass that have not yet been run (43 expected) covering DB/triggers, API auth/ownership/username rules, concurrent idempotency & overdrafts, real `TransferService` workflow rollback, reversals, keyset pagination, `@TempDir` integrity/reconciliation tampering checks, maximum transaction amount & balance overflow checks (`MaxAmountValidationIntegrationTest`), in-memory rate limiting (`RateLimitIntegrationTest`), and audit regression tests for overflow, null bodies, exact reconciliation totals and decimal amounts (`AuditRegressionIntegrationTest`).
  - Live HTTP + SQLite trigger verification passed 17/17 checks in Session 05.
  - `.github/workflows/ci.yml` and `.github/scripts/ci_checks.py` now enforce build, `-Xlint` compile, YAML/float lint, isolated JUnit tests, JAR packaging, secret scanning, `SKILL.md` frontmatter/naming/`SB-3` checks, Brain note schema checks, and wikilink/ADR citation checks.
- **What did not work:**
  - `src/test/resources/appication.properties` was misspelled (missing `l`), risking test fallback to the development DB configuration (`DEF-10`).
  - Initial implementation lacked an upper-bound transaction cap (`DEF-08`), request rate limiting (`DEF-09`), and complete CI lint/secret/brain/wikilink automation.
  - Combined 14-step live `simulate-transfer` execution has not yet been run end-to-end as a single script, and GitHub Issues are not yet linked in `docs/traceability-matrix.md`.
- **What changed / improved:** Removed `appication.properties` in favor of `src/test/resources/application.properties` (`./target/test-data/test_ledger.db`), added max-amount validation and in-memory rate limiting with regression tests (`DEF-08`, `DEF-09`), updated `docs/openapi.yaml` for `429`, updated `docs/traceability-matrix.md` with real PRs `#7`–`#25`, and added `.github/scripts/ci_checks.py` to `.github/workflows/ci.yml`.
- **Pending external CI step:** Push changes via PR and confirm `.github/workflows/ci.yml` passes on GitHub Actions.

### SDLC Stage 4 — Review (`Pending — Manual Team Activities Required`)
- **Status:** **Not yet executed.** Code inspection and JUnit tests do **not** replace live demonstrations.
- **Remaining Manual Checklist for Team:** see [`STAGE4-MANUAL-CHECKLIST.md`](../../STAGE4-MANUAL-CHECKLIST.md) (single source of truth; every item there is unchecked until the team performs it and records evidence).

---

## Part 2 — Implementation Milestone Notes (`docs/development-plan.md`)

- **Dev Plan Stages 1–2 (Foundation, Auth, Wallets, Funding, Ledger Core):** Implemented and verified locally (`PR #9`, `#10`, `#12`, `#14`); fixed Jackson 3 (`tools.jackson.databind`) imports for Spring Boot 4.1.2.
- **Dev Plan Stages 3–4 (Transfers, Idempotency, Concurrency):** Implemented and verified with multi-threaded concurrency tests (`PR #13`, `#21`); strengthened with `TransferWorkflowRollbackAndUnitTest` (`PR #23`).
- **Username Enhancement:** Added case-insensitive unique `username` (`3–20` `[A-Za-z0-9_]`) and username wallet routes while keeping internal UUIDs intact.
- **Dev Plan Stages 5–6 (Reversals, Ledger History, Integrity, Reconciliation):** Implemented and verified via JUnit (`PR #22`, `#24`) and live disposable-DB HTTP/SQLite checks.
- **Dev Plan Stage 7 (Local Deliverables & Final Audit Hardening):** Completed `README.md`, `docs/openapi.yaml` (incl. `429`), `ai-sessions/`, `CHANGELOG.md`, `.gitignore`/`.env.example`, max transaction amount validation, in-memory rate limiting, `src/test/resources/application.properties` fix, `brain/resources/api-key-authentication.md`, CI validation script (`.github/scripts/ci_checks.py`), and Second Brain/traceability alignment. GitHub PR review, CI cloud run, Stage 4 live demos, and release tag remain pending.
