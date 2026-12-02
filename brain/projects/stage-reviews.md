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

### SDLC Stage 4 — Review (`Local Review Complete; GitHub PR/CI & Release Tag Pending`)
- **Scope:** Live functional demonstration on disposable SQLite DBs, end-to-end `simulate-transfer` (14 steps), live `local-check`, live `brain-query`, end-to-end requirement traceability (`FR-2.5`), and `v1.0.0` release notes preparation (no Git commits, pushes, or tags created).
- **What worked:**
  - `.\mvnw.cmd clean test` passed **43/43 JUnit tests** (0 failures, 0 errors, 0 skipped) on Java 21.0.7, including the 2 final-audit regression tests (`reconciliationReportsExactTotalsBeyondInt64AndModifiesNothing` and `decimalMonetaryAmountsAreRejectedWithoutAnyStateChange`).
  - `python .github/scripts/ci_checks.py` printed `All CI repository validation checks PASSED (lint, secrets, skills, brain schema, wikilinks, ADR citations).`
  - `.\mvnw.cmd clean package -DskipTests` built `target/financial-ledger-api-0.0.1-SNAPSHOT.jar` cleanly (`BUILD SUCCESS`).
  - Live `local-check` on disposable DB (`target/stage4-demo/demo_ledger.db`, port `18080`) returned `GET /health` → `200 {"status":"UP"}` and shut down cleanly.
  - Live functional demonstration verified all core flows: registration (`201`), INR wallet creation (`201`, balance `0`), admin funding (`200`, `10000`), balance lookup via username and UUID routes (`200`), transfer (`201`, `3500`), idempotent replay (`200`, `Idempotent-Replayed: true`), idempotency-key misuse (`409 IDEMPOTENCY_CONFLICT`), concurrent same-key requests (`[200, 201]`, 1 transfer), concurrent overdraft protection (`[201, 409]`), ledger history (`200`, 4 entries), transfer reversal (`201`) + duplicate reversal rejection (`409 TRANSFER_NOT_REVERSIBLE`), ledger integrity (`200 PASS`, 10 entries, `chainValid: true`, `checkpointValid: true`), and reconciliation (`200 PASS`, balanced `22000` INR).
  - `simulate-transfer` skill executed all 14 steps end-to-end on a dedicated disposable DB (`target/stage4-demo/simulate_transfer.db`, port `18081`), ending with `alice=1000`, `bob=9000`, and `GET /admin/reconciliation` `PASS` (`19000` INR balanced).
  - Live `brain-query` answered the idempotency & duplicate-transfer question from cited Second Brain notes (`[[api-idempotency-keys]]`, `[[race-conditions]]`, `[[sqlite-acid-transactions-final]]`, `[[srs-requirements-notes]]`).
  - Requirement traceability walkthrough (`FR-2.5`) verified from `[[api-idempotency-keys]]` → SRS v1.3 `FR-2.5` → `ADR-006` → `TransferController` / `TransferService` → `TransferAndConcurrencyIntegrationTest`.
- **What did not work / Minor issues observed:**
  - `javac` test compilation emitted deprecation warnings for `tools.jackson.databind.JsonNode.asText()` in existing test files (`AdminIntegrityAndReconciliationTest`, `ApiMilestoneIntegrationTest`, `AuditRegressionIntegrationTest`, `TransferAndConcurrencyIntegrationTest`, `TransferWorkflowRollbackAndUnitTest`); `src/main` compiled with 0 warnings.
  - External GitHub/team items remain outside local execution scope: PR review/merge for recent local hardening changes, GitHub Actions cloud CI run, GitHub Issues linking in `docs/traceability-matrix.md`, SRS PDF regeneration for `docs/srs-change-record.md`, and `v1.0.0` Git tag creation.
- **Improvements / Limitations:**
  - Replace deprecated `JsonNode.asText()` calls in test files in a future maintenance pass.
  - System is single-instance by design (SQLite WAL + in-memory `RateLimitService`).
  - `STAGE4-MANUAL-CHECKLIST.md` remains the record of team/GitHub sign-off items.
- **Overall readiness:** **Ready for local sign-off and final PR/release approval** once the team completes GitHub PR review, confirms the GitHub Actions CI run, and creates the `v1.0.0` release tag.

---

## Part 3 — Final Submission Alignment Update (2026-12-02)

This section resolves earlier pre-run notes in Parts 1–2 (such as the 2026-11-28 `41/43` interim count and pending Stage 2/3 file paths) against the final verified repository state on **2026-12-02**:

- **Stage 2 (Design) Status — Complete (Local):**
  - `docs/architecture.md` now includes the verified **UML Component Diagram**, **UML Class Diagram**, **ER Diagram** (matching `schema.sql`), and sequence diagrams.
  - All 6 ADRs (`ADR-001` through `ADR-006`) are `Accepted`, aligned with implementation, and cite distilled `brain/resources/` notes.
  - Required root skills (`skills/brain/brain-refine/SKILL.md`, `skills/brain/brain-query/SKILL.md`, `skills/local-check/SKILL.md`) are present alongside `brain/skills/`, with valid frontmatter and `SB-3` citations.
- **Stage 3 (Testing & CI) Status — Complete Locally (GitHub Cloud CI Run Pending Push):**
  - All **43/43 JUnit tests** across 10 test classes pass (`0` failures, `0` errors, `0` skipped) on an isolated SQLite configuration (`src/test/resources/application.properties` + `@TempDir`), directly verifying `DEF-11`–`DEF-15`.
  - `.\mvnw.cmd -X compile` verified `compilerArgs = [-Xlint:unchecked, -Xlint:deprecation]` (`DEF-14`).
  - `.\mvnw.cmd package -DskipTests` built `target/financial-ledger-api-0.0.1-SNAPSHOT.jar` (`BUILD SUCCESS`).
  - `python .github/scripts/ci_checks.py` passes including root `skills/` and Stage 2/3 submission path checks.
  - Stage 3 submission deliverables added: `tests/README.md`, `docs/testing.md`, `docs/defects.md`, `docs/traceability.md`, and `skills/simulate-transfer/SKILL.md`.
  - Live `local-check` and 14-step `simulate-transfer` skill evaluations re-executed and passed on 2026-12-02 against a dedicated disposable DB (`target/stage3-eval/simulate_eval.db`).
  - External GitHub items remaining: pushing the branch to trigger a fresh `.github/workflows/ci.yml` cloud run, team PR review, linking GitHub Issues, and creating the release tag.

- **Dev Plan Stages 1–2 (Foundation, Auth, Wallets, Funding, Ledger Core):** Implemented and verified locally (`PR #9`, `#10`, `#12`, `#14`); fixed Jackson 3 (`tools.jackson.databind`) imports for Spring Boot 4.1.2.
- **Dev Plan Stages 3–4 (Transfers, Idempotency, Concurrency):** Implemented and verified with multi-threaded concurrency tests (`PR #13`, `#21`); strengthened with `TransferWorkflowRollbackAndUnitTest` (`PR #23`).
- **Username Enhancement:** Added case-insensitive unique `username` (`3–20` `[A-Za-z0-9_]`) and username wallet routes while keeping internal UUIDs intact.
- **Dev Plan Stages 5–6 (Reversals, Ledger History, Integrity, Reconciliation):** Implemented and verified via JUnit (`PR #22`, `#24`) and live disposable-DB HTTP/SQLite checks.
- **Dev Plan Stage 7 (Local Deliverables & Final Audit Hardening):** Completed `README.md`, `docs/openapi.yaml` (incl. `429`), `ai-sessions/`, `CHANGELOG.md`, `.gitignore`/`.env.example`, max transaction amount validation, in-memory rate limiting, `src/test/resources/application.properties` fix, `brain/resources/api-key-authentication.md`, CI validation script (`.github/scripts/ci_checks.py`), and Second Brain/traceability alignment. GitHub PR review, CI cloud run, Stage 4 live demos, and release tag remain pending.
