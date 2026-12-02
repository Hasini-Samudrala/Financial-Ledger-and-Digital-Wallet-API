# Changelog

All notable local milestones for the **Financial Ledger & Digital Wallet API** are documented below.
Git repository history includes merged pull requests `#1` through `#25` on `main`. Proposed `v1.0.0` release notes below are based strictly on locally verified work; no Git commit or release tag has been created yet pending final team/GitHub review.

## [1.0.0] - Proposed Release (Local Stage 4 Verified: 2026-11-29)

### Added
- **Foundation & Database:** SQLite WAL-mode initialization (`schema.sql`), `PRAGMA foreign_keys = ON`, `synchronous = FULL`, `busy_timeout = 5000`, auto-created `SYSTEM_FUNDING_INR` / `SYSTEM_FUNDING_USD` accounts, genesis `integrity_checkpoints` row, and explicit `BEGIN IMMEDIATE` transaction executor with bounded `SQLITE_BUSY` retry (`503 Retry-After: 1`).
- **Authentication & Users:** `POST /users` with unique case-insensitive usernames (`3–20` `[A-Za-z0-9_]`), internal UUID primary keys, `flw_<userId>.<secret>` API keys (256-bit `SecureRandom`, salted SHA-256, `MessageDigest.isEqual`), and `X-User-API-Key` / `X-Admin-API-Key` security filter.
- **Wallets & Funding:** `POST /users/{username}/wallets`, `GET /users/{username}/wallets/{currencyCode}`, `GET /wallets/{walletId}`, and `POST /admin/funding` with balanced double-entry ledger records.
- **Transfers & Idempotency:** `POST /transfers` and `GET /transfers/{transferId}` with per-user case-sensitive `Idempotency-Key`, `Idempotent-Replayed: true` replay, `409 IDEMPOTENCY_CONFLICT`, `409 INSUFFICIENT_FUNDS`, and concurrent overdraft protection.
- **Reversals & Ledger History:** `POST /transfers/{transferId}/reversal` (full, once-only compensating `REVERSAL` transaction) and `GET /wallets/{walletId}/ledger-entries` (ascending keyset pagination, default 20 / max 100).
- **Ledger Integrity & Reconciliation:** `GET /admin/ledger-integrity` (SHA-256 hash chain + HMAC-SHA-256 checkpoint verification) and `GET /admin/reconciliation` (consistent `BEGIN DEFERRED` snapshot).
- **Amount Cap & Balance Overflow Protection:** Configurable `app.max-transaction-amount-minor` (`100000000000` default) enforced in `FundingService` and `TransferService`, plus `Math.addExact` balance overflow checks and `MaxAmountValidationIntegrationTest`.
- **In-Memory Rate Limiting:** Lightweight single-instance `RateLimitService` and `RateLimitFilter` (keyed by authenticated `userId` or client IP, plus failed-auth IP throttling in `ApiKeyAuthFilter`), returning `429 Too Many Requests` (`RATE_LIMIT_EXCEEDED`) with `Retry-After`, verified by `RateLimitIntegrationTest` and documented in `docs/openapi.yaml`.
- **CI Validation & Second Brain Completion:** Added `.github/scripts/ci_checks.py` and updated `.github/workflows/ci.yml` with YAML/Java lint, secret scanning, `SKILL.md` frontmatter/naming checks, Brain note schema validation, broken wikilink checks, and Maven `package` verification. Added `brain/resources/api-key-authentication.md` and linked it in `ADR-002`, `brain/index.md`, and `brain/skills/brain-ingest/SKILL.md`.
- **Documentation & Deliverables:** `README.md`, `docs/openapi.yaml`, `docs/architecture.md`, `docs/adr/ADR-001`–`ADR-006`, `docs/development-plan.md`, `docs/traceability-matrix.md` (with merged PRs `#7`–`#25`), `ai-sessions/`, Second Brain stage reviews, defect log (`DEF-01`–`DEF-10`), and skill evaluations.

### Fixed
- Final audit pass (2026-11-28; subsequently verified in the 2026-11-29 and 2026-12-02 test runs): exact reconciliation totals beyond the signed 64-bit range (`DEF-13`), Java compiler lint genuinely enabled via `pom.xml` (`DEF-14`), strict integer JSON amounts (`StrictJsonNumbersConfig`, `DEF-15`), regression tests for reconciliation overflow and decimal amounts, SRS change record `docs/srs-change-record.md` (username wallet route, HTTP 429, exact totals), reconciled test-count documentation, and `STAGE4-MANUAL-CHECKLIST.md`.
- Reversal balance overflow guard and literal-`null` body contract (`DEF-11`, `DEF-12`).
- Upgraded `org.xerial:sqlite-jdbc` from `3.50.3.0` to `3.51.3.0` to resolve the SQLite WAL-reset bug (`DEF-01`).
- Corrected insufficient-funds HTTP status from `422` to `409` per SRS v1.3 (`DEF-04`).
- Replaced misspelled `src/test/resources/appication.properties` with `src/test/resources/application.properties` (`DEF-10`).
- Removed leading blank line before YAML frontmatter in `brain/resources/sqlite-acid-transactions-final.md` and resolved broken wikilinks (`DEF-07`, `DEF-10`).
- Updated `docs/architecture.md`, `README.md`, and `pom.xml` metadata to match the actual codebase and portable build instructions.

### Test status
- Stage 4 verified run (2026-11-29): **43 JUnit tests, 0 failures, 0 errors, 0 skipped** (`.\mvnw.cmd clean test` on Java 21.0.7), `python .github/scripts/ci_checks.py` (`PASSED`), `.\mvnw.cmd clean package -DskipTests` (`BUILD SUCCESS`), plus live `local-check`, full functional demonstration, 14-step `simulate-transfer`, and `brain-query` on disposable SQLite databases.

### Pending
- Pull request review and GitHub Actions CI run for the latest local hardening and Stage 4 review documentation changes.
- Linking GitHub Issues in `docs/traceability-matrix.md` (if tracked by the team) and regenerating the SRS PDF with `docs/srs-change-record.md`.
- Creating the `v1.0.0` Git release tag after team sign-off.
