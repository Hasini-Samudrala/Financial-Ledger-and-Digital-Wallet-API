# Session 08 – Audit Hardening, CI Completion, and SDLC Alignment

- **Date:** 2026-11-28
- **AI Tool / Model:** Antigravity AI coding assistant (exact model version not recorded in repository logs; an earlier draft of this line named model versions that cannot be verified and was removed)
- **Prompt Summary:** Review external audit findings against the actual codebase, implement targeted correctness/security hardening (`maxTransactionAmountMinor`, overflow protection, null-body validation, in-memory rate limiting, generated security-password suppression), fix remaining SDLC gaps (`src/test/resources/application.properties`, `ci_checks.py`, `api-key-authentication.md`, `SB-3` citations, traceability PR mapping, stage reviews, defect log, skill evaluations, changelog, OpenAPI `429`), and verify locally without committing or pushing.
- **Requirements Addressed:** `FR-2.8`, `NFR-3`, `NFR-5`, `NFR-6`, `SB-1`–`SB-4`, `SE-2`, `SE-3`, `SE-5`, `SE-7`, `CI-1`–`CI-6`, `TQ-7`, `TQ-8`

## Files Changed
- **Java source:** `FinancialLedgerApiApplication.java`, `AppProperties.java`, `FundingService.java`, `AdminFundingController.java`, `TransferService.java`, `TransferController.java`, `ApiKeyAuthFilter.java`, `SecurityConfig.java`, `RateLimitService.java`, `RateLimitFilter.java`
- **Configuration & Build:** `src/main/resources/application.properties`, `src/test/resources/application.properties` (removed misspelled `appication.properties`), `pom.xml`, `.github/workflows/ci.yml`, `.github/scripts/ci_checks.py`
- **Tests:** `MaxAmountValidationIntegrationTest.java`, `RateLimitIntegrationTest.java`, `AuditRegressionIntegrationTest.java`
- **Documentation & Second Brain:** `README.md`, `CHANGELOG.md`, `docs/architecture.md`, `docs/openapi.yaml`, `docs/traceability-matrix.md`, `docs/adr/ADR-002-api-key-format-and-storage.md`, `brain/resources/api-key-authentication.md`, `brain/resources/sqlite-acid-transactions-final.md`, `brain/index.md`, `brain/log.md`, `brain/skills/brain-ingest/SKILL.md`, `brain/projects/defect-log.md`, `brain/projects/skill-evaluations.md`, `brain/projects/stage-reviews.md`, `ai-sessions/README.md`, `ai-sessions/session-08-audit-hardening-and-sdlc-completion.md`

## Design Decisions & Hardening Summary
- Preserved core double-entry accounting, `BEGIN IMMEDIATE`/`BEGIN DEFERRED` locking, SHA-256 hash chain, HMAC checkpoint, idempotency, and reversal semantics.
- Added `app.max-transaction-amount-minor` (`100000000000` default) plus `Math.addExact` overflow guards in `FundingService`, `TransferService.createTransfer`, and `TransferService.reverseTransfer`.
- Handled literal JSON `null` bodies in `AdminFundingController` and `TransferController` with `400 VALIDATION_ERROR`.
- Added lightweight single-instance in-memory `RateLimitService` + `RateLimitFilter` + failed-auth IP throttling (`429 RATE_LIMIT_EXCEEDED`, `Retry-After`) and documented its single-instance/restart limitations and `429` OpenAPI responses.
- Excluded unused `UserDetailsServiceAutoConfiguration` in `FinancialLedgerApiApplication` so Spring Boot does not generate an unused in-memory user password.

## AI-Generated Work vs. Human Review
- **AI-generated:** Hardening code, regression tests, `.github/scripts/ci_checks.py`, `api-key-authentication.md`, and SDLC documentation updates.
- **Human verification:** Pending team PR review, GitHub Actions cloud execution, and Stage 4 live review session.

## Targeted hardening sub-pass (late 2026-11-28)
Within this session a smaller targeted pass added: literal-`null` body checks for funding and transfers, the reversal balance-overflow guard, three `AuditRegressionIntegrationTest` regression tests (null bodies, funding/transfer overflow, reversal overflow), the repaired `api-key-authentication.md` note, CI environment-variable names aligned with `application.properties` (`ADMIN_API_KEY`, `LEDGER_HMAC_SECRET`), and exclusion of Spring's generated default user/password (`UserDetailsServiceAutoConfiguration`). Its last recorded result was 41 tests passing; no commits or tags were created.

## Tests Executed & Actual Results
- **CI repository validation (`python .github/scripts/ci_checks.py`):** **PASS** (YAML/float lint, secret scan, `SKILL.md` frontmatter/naming/`SB-3`, Brain note schema, wikilinks, ADR `SB-3` citations).
- **Automated Maven test suite (`.\mvnw.cmd -B clean test`):** **41 tests run, 0 failures, 0 errors, 0 skipped** (`BUILD SUCCESS`); isolated test database verified under `./target/test-data/test_ledger.db` (no `./data/` created).
- **Maven packaging (`.\mvnw.cmd -B package -DskipTests`):** **PASS** (`BUILD SUCCESS`).

## Remaining Pending Activities
- Push changes via feature branch and PR; obtain teammate human review and confirm GitHub Actions CI passes on `pull_request` and `push`.
- Link GitHub Issues in `docs/traceability-matrix.md` if tracked in GitHub Issues.
- Complete **Stage 4** live activities: live client FR demonstration, combined 14-step live `simulate-transfer` execution, live `local-check` and `brain-query` runs, requirement walkthrough (`Brain note → ADR → code → test`), and final release tag.
