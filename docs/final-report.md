# Final Project Report â€” Financial Ledger & Digital Wallet API

**Course Project:** Software Engineering â€” Project 2 (Financial Ledger & Digital Wallet)
**Team Name:** Team 404
**Repository:** https://github.com/Hasini-Samudrala/Financial-Ledger-and-Digital-Wallet-API
**Report Date:** 2026-12-02

---

## 1. Cover and Summary

### Team Members
| Member | Roll Number | GitHub Handle / Git Author(s) | Email (from Git history) |
|---|---|---|---|
| Samudrala Hasini | `BT2024113` | `Hasini` | `Samudrala.Hasini@iiitb.ac.in` |
| Pasham Godha | `BT2024082` | `Godha-2006` | `pashamgodha@gmail.com` |
| Perla Brinda | `IMT2024013` | `Brixbiru` | `meliodas.ave7@gmail.com` |

### Problem Statement
Digital wallet systems must prevent race-condition overdrafts, duplicate money movement under network retries, floating-point rounding errors, and silent tampering of historical accounting records. The goal of this project is to design, build, document, and verify a simulated multi-currency digital wallet and double-entry financial ledger REST API (never holding real money) using an AI-assisted Software Development Lifecycle (SDLC) grounded in an Obsidian Second Brain and reusable Agent Skills.

### Project Summary
The system is a self-contained backend REST API built with **Java 21**, **Spring Boot 4.1.2**, **JDBC** (no ORM), and **SQLite** (`sqlite-jdbc:3.51.3.0` in WAL mode), accompanied by a lightweight static web console (`src/main/resources/static/`). It delivers:
- User registration with unique case-insensitive usernames and salted SHA-256 `flw_<userId>.<secret>` API keys (`ADR-002`).
- Multi-currency wallets (`INR`, `USD`, scale `2`) stored strictly as 64-bit integer minor units (`ADR-001`, `ADR-005`).
- Double-entry admin funding, idempotent wallet-to-wallet transfers serialized via `BEGIN IMMEDIATE` (`ADR-003`), and once-only compensating transfer reversals.
- Database immutability triggers, a SHA-256 ledger hash chain with an atomic `HMAC-SHA-256` checkpoint (`ADR-004`), and read-only `BEGIN DEFERRED` integrity and `BigInteger` reconciliation endpoints.
- **43 automated JUnit 5 tests** (all passing on 2026-12-02), repository CI checks (`.github/scripts/ci_checks.py`), and an interactive `Promise.all` concurrency testing web UI.

---

## 2. Scope and Functional Requirement Status

Requirements are assessed against `brain/srs/Financial_Ledger_Digital_Wallet_SRS_v1.3.pdf` and accepted clarifications in `docs/srs-change-record.md` (`CR-1`â€“`CR-3`).

| Req Group / ID | Requirement Summary | Status | Evidence & Notes |
|---|---|---|---|
| **FR-1.1** | User registration with unique username and single-display API key | **Done** | `UserController`, `UserService`, `ApiKeyService`; verified by `ApiMilestoneIntegrationTest.userRegistrationValidationDuplicateAndAuthenticationEnforced` (`CR-1` clarifies username input). |
| **FR-1.2, FR-1.3** | One wallet per currency (`INR`, `USD`), zero initial balance, lookup | **Done (as amended by CR-1)** | Implemented on username routes (`/users/{username}/wallets`, `/users/{username}/wallets/{currencyCode}`) plus `/wallets/{walletId}` (`WalletController`, `WalletService`). The implemented username-based routes follow the accepted clarification `CR-1`, documented in `docs/srs-change-record.md`; the original SRS PDF still shows the earlier `{userId}` route wording. |
| **FR-1.4** | Admin funding from system funding account via double entry | **Done** | `AdminFundingController`, `FundingService`, auto-created `SYSTEM_FUNDING_INR`/`USD`; verified by `ApiMilestoneIntegrationTest` and `MaxAmountValidationIntegrationTest`. |
| **FR-1.5** | UUID internal resource IDs | **Done** | All DB primary/foreign keys are UUIDs; malformed path UUIDs fail validation before DB queries (`WalletService.validateUuid`). |
| **FR-2.1â€“FR-2.9** | Transfers, double-entry debit/credit, atomicity, `Idempotency-Key`, minor-unit bounds, auth/ownership | **Done** | `TransferController`, `TransferService`, `IdempotencyRepository`, `StrictJsonNumbersConfig`; verified by 8 tests in `TransferAndConcurrencyIntegrationTest`, `TransferWorkflowRollbackAndUnitTest`, `MaxAmountValidationIntegrationTest`, and `AuditRegressionIntegrationTest`. |
| **FR-3.1â€“FR-3.5** | Concurrency safety, `BEGIN IMMEDIATE` before balance checks, rollback, `SQLITE_BUSY` `503` retry | **Done** | `SqliteTransactionExecutor` (`autoCommit=true`, `BEGIN IMMEDIATE`, 3Ã—50 ms retry -> `503 Retry-After: 1`); verified by `concurrentDuplicateRequestsCreateOnlyOneTransfer`, `concurrentTransfersPreventOverdrafts`, and `databaseBusyMapsTo503WithRetryAfterHeader`. |
| **FR-4.1â€“FR-4.4** | Immutable ledger entries, hash-chain fields, integrity check, HMAC checkpoint | **Done** | `schema.sql` `BEFORE UPDATE`/`DELETE` triggers, `LedgerHashChainService`, `AdminLedgerService.verifyIntegrity`; verified by `DatabaseAndLedgerCoreTest` and `AdminIntegrityAndReconciliationTest`. |
| **FR-4.5â€“FR-4.7** | Compensating reversals, once-only reversal, ascending keyset pagination (max 100) | **Done** | `TransferService.reverseTransfer`, `uq_one_reversal_per_transfer`, `WalletService.getLedgerHistory`; verified by all 5 tests in `ReversalAndLedgerHistoryIntegrationTest`. |
| **FR-5.1â€“FR-5.4** | Per-currency totals, per-transaction balance, stored vs ledger balances, consistent snapshot | **Done** | `AdminLedgerService.reconcile` (`BEGIN DEFERRED`, exact `BigInteger` sums per `CR-3`); verified by `AdminIntegrityAndReconciliationTest` and `AuditRegressionIntegrationTest`. |
| **TBD-04, TBD-07** | Idempotency record retention policy; demo-funding reset/limits | **Not Done (Deferred)** | Explicitly deferred in SRS Appendix C and `README.md`. |

---

## 3. Architecture and Key Design Decisions

### System Architecture & Major Components
The system follows a strict layered architecture (`docs/architecture.md` Â§3, UML Component Diagram Â§3.1, UML Class Diagram Â§3.2) without an ORM:

1. **Static Web UI (`src/main/resources/static/`):** Vanilla HTML/CSS/JS console (`index.html`, `styles.css`, `app.js`) providing Dashboard, Wallet Operations, `Promise.all` Concurrency Lab, and Ledger/Audit views while storing keys strictly in browser memory.
2. **Security & Rate-Limit Filters (`com.finledger.api.security`):** `SecurityConfig` configures stateless filtering (`SessionCreationPolicy.STATELESS`, HTTP Basic/form login/default user disabled). `ApiKeyAuthFilter` exempts `GET /health`, `POST /users`, and `SecurityConfig.STATIC_UI_PATHS`, authenticating all other routes via `X-User-API-Key` or `X-Admin-API-Key`. `RateLimitFilter` + `RateLimitService` apply single-instance in-memory fixed-window limits (`429 RATE_LIMIT_EXCEEDED`, `CR-2`).
3. **Controllers & Services:** `UserController`/`UserService`, `WalletController`/`WalletService`, `AdminFundingController`/`FundingService`, `TransferController`/`TransferService`, `AdminLedgerController`/`AdminLedgerService`, and `HealthController` separate HTTP validation from transactional business logic and ownership checks (`authenticatedUserId.equals(wallet.userId())`).
4. **Persistence & Integrity (`com.finledger.api.db`, `ledger`, `config`):** `SqliteConfig` applies per-connection PRAGMAs (`foreign_keys=ON`, `synchronous=FULL`, `busy_timeout=5000`); `DatabaseInitializer` enables WAL mode and initializes `schema.sql`, `SYSTEM_FUNDING_*` accounts, and genesis `integrity_checkpoints` row `1`; `SqliteTransactionExecutor` manages `BEGIN IMMEDIATE` writes and `BEGIN DEFERRED` reads across parameterised JDBC repositories (`UserRepository`, `WalletRepository`, `LedgerRepository`, `TransferRepository`, `IdempotencyRepository`).

### Important Data Flows & Database Design
- **Write Flow (Funding / Transfer / Reversal):** Validate request -> acquire `BEGIN IMMEDIATE` write lock -> check idempotency/state/balance -> insert `transfers` & `ledger_transactions` -> append balanced `ledger_entries` chained from the previous `entry_hash` -> update `wallets.stored_balance_minor` -> update `integrity_checkpoints` HMAC -> `COMMIT` (or `ROLLBACK` on any failure).
- **Database Schema & Diagrams:** `schema.sql` defines 8 tables (`users`, `wallets`, `ledger_accounts`, `ledger_transactions`, `ledger_entries`, `transfers`, `idempotency_records`, `integrity_checkpoints`), 4 immutability triggers, and `CHECK` constraints enforcing integer minor units and non-negative balances. Full ER, UML Component, UML Class, and sequence diagrams are documented in [docs/architecture.md](architecture.md).

### Key Design Decisions (ADRs)
| ADR | Decision | Core Rationale |
|---|---|---|
| `ADR-001` | SQLite + raw JDBC (no ORM); 64-bit integer minor units | Satisfies SRS Â§2.5/Â§6.1, avoids ORM auto-flush surprises, eliminates floating-point rounding (`[[monetary-precision]]`). |
| `ADR-002` | `flw_<userId>.<secret>` API key; 256-bit `SecureRandom`; salted SHA-256 + `MessageDigest.isEqual` | Enables `O(1)` primary-key lookup without storing plaintext secrets or timing side-channels (`[[api-key-authentication]]`). |
| `ADR-003` | `sqlite-jdbc:3.51.3.0` WAL; `BEGIN IMMEDIATE` with `autoCommit=true`; 3Ã—50 ms retry -> `503` | Fixes SQLite 3.50.3 WAL-reset corruption (`DEF-01`); avoids `@Transactional` / `setAutoCommit(false)` deferred-lock race (`[[race-conditions]]`). |
| `ADR-004` | Global SHA-256 chain (32-byte zero genesis), canonical binary encoding, `HMAC-SHA-256` checkpoint | Deterministic tamper detection across entries and full-chain rewrites using external `LEDGER_HMAC_SECRET`. |
| `ADR-005` | `INR` & `USD` (scale 2); startup `SYSTEM_FUNDING_*` accounts | Keeps decimal scale uniform and funding double-entry balanced out of the box. |
| `ADR-006` | Standard error envelope, ascending keyset pagination (`limit` max 100), strict integer JSON | Prevents pagination drift, hides internal hashes, and rejects decimal JSON inputs (`StrictJsonNumbersConfig`, `DEF-15`). |

---

## 4. Testing and Quality of AI-Generated Code

### Testing Strategy & Automated Results
The automated suite resides in `src/test/java/com/finledger/api/` ([tests/README.md](../tests/README.md), [docs/testing.md](testing.md)) and runs strictly against an isolated test configuration (`src/test/resources/application.properties` -> `./target/test-data/test_ledger.db`, plus `@TempDir` databases).

- **Latest Verified Automated Run (2026-12-02):** **43 tests run, 43 passed, 0 failures, 0 errors, 0 skipped** across 10 test classes (`BUILD SUCCESS`).
  - *Unit tests (5):* `TransferService.computeFingerprint`, `LedgerRepository.validateBalanced`, `GlobalExceptionHandler.handleBusy` (`503`), `LedgerHashChainService` determinism, `RateLimitService` thread-safety.
  - *Integration & Security tests:* Schema/PRAGMAs/immutability triggers (`DatabaseAndLedgerCoreTest`, 5), Auth/Registration/Wallets/Funding (`ApiMilestoneIntegrationTest`, 4), Reversals & Pagination (`ReversalAndLedgerHistoryIntegrationTest`, 5), Admin Integrity & Reconciliation (`AdminIntegrityAndReconciliationTest`, 6), Amount Caps (`MaxAmountValidationIntegrationTest`, 1), Rate Limiting (`RateLimitIntegrationTest`, 4), Audit Regressions (`AuditRegressionIntegrationTest`, 5), Context Load (`FinancialLedgerApiApplicationTests`, 1).
  - *Multi-threaded System/Concurrency tests:* `concurrentDuplicateRequestsCreateOnlyOneTransfer`, `concurrentTransfersPreventOverdrafts` (`TransferAndConcurrencyIntegrationTest`, 8 total), and `concurrentReversalAttemptsCreateOnlyOneReversal` using `CountDownLatch` + `ExecutorService`.
- **CI & Packaging Checks (2026-12-02):** `python .github/scripts/ci_checks.py` (`PASSED`), `.\mvnw.cmd ... -X compile` (`-Xlint:unchecked`, `-Xlint:deprecation` verified, `BUILD SUCCESS`), and `.\mvnw.cmd ... package -DskipTests` (`BUILD SUCCESS`).

### Manual Testing & Live Demonstrations (Distinct from Automated JUnit Tests)
- **Live HTTP/SQLite Smoke Test (Session 05):** 17-step live check verifying DB immutability triggers (`sqlite3.IntegrityError`), reversals, and pagination.
- **Stage 4 Live Local Review (2026-11-29, disposable `target/stage4-demo/demo_ledger.db`):** Live end-to-end verification of `FR-1`â€“`FR-5`, `local-check`, 14-step `simulate-transfer`, and `brain-query`.
- **Live Browser UI & `Promise.all` Concurrency Demonstration (2026-12-02, disposable `./target/demo_ui.db`):**
  - *Same idempotency-key test:* `5` simultaneous requests produced `1` original successful transfer (`201`) and `4` idempotent replays (`200`), debiting the source wallet only once.
  - *Different-key overdraft test:* `5` simultaneous requests of `15,000` minor units each produced `2` successful transfers (`201`) and `3` rejected requests (`409 INSUFFICIENT_FUNDS`), leaving Alice's final balance at `10,000` minor units (`â‚¹100`) and Bob's final balance at `40,000` minor units (`â‚¹400`).
  - *Ledger integrity & reconciliation:* Ledger integrity verification returned `PASS` and double-entry reconciliation returned `PASS` across `10` ledger entries, with INR total debits and credits of `90,000` minor units each, `2/2` wallets matched, zero unbalanced transactions, and zero wallet discrepancies.
- **Stage 3 Skill Re-Evaluation (2026-12-02, disposable `target/stage3-eval/simulate_eval.db`):** Re-ran `local-check` (`GET /health` -> `200 UP`) and all 14 steps of `simulate-transfer` (`[200, 201]` same-key, `[201, 409]` overdraft, reconciliation `200 PASS`).

### Quality Evaluation of AI-Generated Code & Defect Tracking
AI-generated code was reviewed through targeted project audits (`ai-sessions/session-01`, `session-08`, `session-09`), automated CI checks, and regression tests (`docs/defects.md`, `brain/projects/defect-log.md`). Fifteen verified defects (`DEF-01`â€“`DEF-15`) were logged and resolved, including:
- `DEF-01`: `sqlite-jdbc:3.50.3.0` WAL-reset bug -> upgraded to `3.51.3.0`.
- `DEF-08` & `DEF-11`: Missing transaction cap and `Math.addExact` balance-overflow guards in funding/transfers/reversals -> fixed and verified by `MaxAmountValidationIntegrationTest` and `AuditRegressionIntegrationTest`.
- `DEF-09`: Missing rate limiting -> added `RateLimitService`/`RateLimitFilter` + `RateLimitIntegrationTest`.
- `DEF-10`: Misspelled `src/test/resources/appication.properties` risking test fallback to dev DB -> replaced with `application.properties`.
- `DEF-13`: SQLite `SUM()` overflow beyond `2^63-1` in reconciliation -> replaced with row-by-row `BigInteger` aggregation in `AdminLedgerService` + regression test.
- `DEF-14`: Ineffective `-Dmaven.compiler.compilerArgs` in CI -> configured in `pom.xml` and verified via `-X compile`.
- `DEF-15`: Jackson 3 `ACCEPT_FLOAT_AS_INT` silently truncating `10.5` to `10` -> disabled via `StrictJsonNumbersConfig` + regression test.

---

## 5. Agent Skills and Second Brain Usage

### Agent Skills
Five Agent Skills were authored under `brain/skills/` and mirrored into the required submission tree `skills/` (validated for YAML frontmatter, naming, and `SB-3` citations by `.github/scripts/ci_checks.py`):
- **`skills/simulate-transfer/SKILL.md`:** Defines a 14-step end-to-end HTTP test sequence (registration, wallets, funding, transfer, replay, concurrent same-key, concurrent overdraft, reconciliation) on a disposable DB. Executed live on 2026-11-29 and 2026-12-02 (**Pass**).
- **`skills/local-check/SKILL.md`:** Standardizes pre-PR build, 43-test verification, disposable-DB startup, and `GET /health` validation. Executed live on 2026-11-29 and 2026-12-02 (**Pass**).
- **`skills/brain/brain-query/SKILL.md`:** Guides evidence-backed Q&A over `brain/` notes without inventing facts. Executed live in Stage 4 (2026-11-29) for idempotency/duplicate-transfer prevention (**Pass**).
- **`skills/brain/brain-refine/SKILL.md`:** Guides note refinement and wikilink repair while preserving original meaning; applied in Session 02 and Stage 2/3 review alignment (**Structure Pass**; no separate standalone transcript).
- **`brain/skills/brain-ingest/SKILL.md`:** Template for distilling technical research into `brain/resources/`; used to author `api-key-authentication.md` (**Structure Pass; standalone E2E not logged**).

### Second Brain Vault (`brain/`)
Organized using PARA (`projects/`, `resources/`, `areas/`, `inbox/`, `archive/`) with `brain/index.md` and `brain/log.md`. Eleven distilled technical notes in `brain/resources/` directly shaped design decisions:
- `[[sqlite-wal-mode]]`, `[[spring-transactional]]`, and `[[race-conditions]]` uncovered the Xerial `setAutoCommit(false)` nested-transaction trap and drove `ADR-003`'s `autoCommit=true` + `BEGIN IMMEDIATE` pattern.
- `[[monetary-precision]]`, `[[double-entry-accounting]]`, `[[api-idempotency-keys]]`, `[[api-key-authentication]]`, `[[immutable-audit-trails-and-reversals]]`, and `[[ledger-reconciliation]]` grounded `ADR-001`â€“`ADR-006` and prevented design drift. Every ADR and Skill is programmatically checked for at least one `brain/resources/` citation (`SB-3`) and zero broken `[[wikilinks]]` by `ci_checks.py`.

---

## 6. AI-Assisted Development

### Where AI Assisted
AI assistants (Antigravity coding assistant across Sessions 01â€“08; Claude in Session 09) accelerated:
- Cross-document SRS auditing (`session-01`), ADR drafting and Mermaid diagram generation (`session-02`), Spring Boot JDBC repository/service scaffolding (`session-03`â€“`06`), OpenAPI 3.0.3 and CI script authoring (`session-07`â€“`08`), audit regression hardening (`session-09`), and building the static HTML/JS testing UI.

### Where AI Outputs Were Insufficient or Incorrect & Human Verification
Repository records (`ai-sessions/`, `defect-log.md`) show multiple cases where AI-generated output required correction:
1. **Design & Spec Drift:** Early drafts had conflicting `users` schemas (`api_key_id`), wrong HTTP status (`422` vs `409` for insufficient funds), wrong `ADR-004` checkpoint column names, and broken wikilinks (`DEF-02`â€“`DEF-04`, `DEF-07`).
2. **Silent Configuration & Build Bugs:** `src/test/resources/appication.properties` was misspelled (`DEF-10`), and `-Dmaven.compiler.compilerArgs` in CI was silently ignored by Maven (`DEF-14`).
3. **Edge-Case Blind Spots:** Initial AI implementations missed the `Long.MAX_VALUE` transaction/balance overflow (`DEF-08`, `DEF-11`), SQLite `SUM()` 64-bit overflow (`DEF-13`), Jackson 3's default `ACCEPT_FLOAT_AS_INT` decimal truncation (`DEF-15`), and silent 500 error handling in `GlobalExceptionHandler` (no exception logging).
4. **Documentation Accuracy:** An earlier `session-08` log contained unverified model identifiers that had to be stripped in audit, and stale test counts (`41` vs `43`) persisted until reconciled after re-running Maven.
Human review was carried out through feature-branch PRs (`AGENTS.md` Rule 7) and the `STAGE4-MANUAL-CHECKLIST.md`.

---

## 7. Team Process

### Initial Three-Way Design Division
During the initial design phase, responsibilities were divided across three core areas:
- **Samudrala Hasini (`BT2024113`) â€” User and Wallet Design:** User registration, API-key authentication, wallet creation, wallet ownership, and balance retrieval (corresponding to the initial `user-wallet-design.md` work and `FR-1.1`â€“`FR-1.5`).
- **Perla Brinda (`IMT2024013`) â€” Database and Ledger Design:** Database and ledger architecture, ledger entries, double-entry accounting, and related persistence design (corresponding to the initial `database-ledger-design.md` work).
- **Pasham Godha (`BT2024082`) â€” Transfer and Concurrency Design:** Money transfers, idempotency, concurrency handling, transaction safety, and overdraft prevention (corresponding to the initial `transfer-and-concurrency-design.md` work).

### Implementation & Git-Verified Contributions
While initial design ownership followed the three-way split above, implementation, testing, CI setup, and documentation tasks across PRs `#7`â€“`#27` (**52 commits** on `HEAD`) were shared across feature branches as recorded in Git history (`git shortlog -sn HEAD`):

| Member | Roll Number | Initial Design Ownership | Observed Implementation / Test / Doc Branches & PR Areas | Commits on `HEAD` |
|---|---|---|---|---|
| **Samudrala Hasini** (`Hasini`) | `BT2024113` | User & Wallet Design (`user-wallet-design.md`, `FR-1.1`â€“`FR-1.5`) | DB foundation, ledger core, SHA-256 hash chain, rollback/unit tests, isolated test config, final hardening (`feature/hasini-foundation`, `feature/hasini-ledger`, `final-hardening`) | 21 (13 + 8) |
| **Perla Brinda** (`Brixbiru`) | `IMT2024013` | Database & Ledger Design (`database-ledger-design.md`) | User/wallet endpoints, transfers & idempotency, reversals & ledger history, transfer/concurrency/API tests, PR reviews (`feature/member2-user-wallet`, `feature/member2-transfers`, `feature/brinda-transfer-tests`) | 16 |
| **Pasham Godha** (`Godha-2006`) | `BT2024082` | Transfer & Concurrency Design (`transfer-and-concurrency-design.md`) | Security, admin funding, integrity & reconciliation endpoints/tests, CI workflow, Stage 4 review docs, PR reviews (`feature/member3-docs`, `feature/member3-security-admin`, `feature/ci-final`) | 15 |

- **Coordination & Conflict Resolution:** The team primarily coordinated through in-person meetings and discussions held periodically over the approximately 2â€“3 week project period on selected days whenever discussion or coordination was needed. During these discussions, members reviewed their individual modules, aligned design decisions, and coordinated integration. Major blocking design conflicts (e.g., `user-wallet-design.md`'s 3-column `users` table vs. `database-ledger-design.md`'s `api_key_id`, plus `ADR-002`â€“`ADR-006`) were resolved and recorded in `docs/adr/` on 2026-11-25; code cross-review occurred via GitHub PRs `#7`â€“`#27`.

---

## 8. Challenges

### Technical Challenges
- **SQLite `BEGIN IMMEDIATE` + Xerial Driver Behavior:** Calling `setAutoCommit(false)` (or `@Transactional`) causes `sqlite-jdbc` to issue `BEGIN` (deferred), throwing `cannot start a transaction within a transaction` on `BEGIN IMMEDIATE`. Solved by keeping `autoCommit=true` in `SqliteTransactionExecutor` (`ADR-003`).
- **WAL Corruption Exposure & Numeric Edge Cases:** Resolved `sqlite-jdbc:3.50.3.0` WAL-reset bug (`DEF-01`), SQLite `SUM()` overflow above `2^63-1` via Java `BigInteger` (`DEF-13`), and Jackson 3 decimal truncation via `StrictJsonNumbersConfig` (`DEF-15`).
- **Windows Sandbox & Uninitialized Demo DB Troubleshooting:** Testing required ByteBuddy `-javaagent` to avoid Surefire JVM attach failures in sandbox, and troubleshooting an HTTP 500 registration failure revealed an empty 0-byte `target/demo_ui.db` created after server startup combined with silent `GlobalExceptionHandler.handleUnexpected` handling.

### Team and Coordination Challenges
- Keeping independently developed modules and design documents consistent across the team (e.g., synchronizing schemas, API contracts, and integration boundaries in `DEF-02`, `DEF-03`, and `ADR-002`). The team addressed this through in-person discussions and shared, documented design decisions (`ADR-001`â€“`ADR-006`) before and during implementation.
- Git author identity was inconsistent across some commits, so contribution counts were consolidated under the correct team member.
- Remaining repository administration items (linking GitHub Issues and handling uncommitted local UI and documentation updates under the code freeze) are noted in Section 10.

### AI-Related Challenges
- Detecting subtle silent defects in AI-generated config/code (`appication.properties`, `-Dmaven.compiler.compilerArgs`, Jackson float truncation).
- Enforcing strict evidence rules so AI documentation never extrapolated test counts or model names without actual command runs (`session-08` / `session-09`).

---

## 9. Learnings and Individual Reflections

### Technical, Architectural & Testing Learnings
- **Concurrency & Locking:** Acquiring the database write lock (`BEGIN IMMEDIATE`) *before* reading balances is essential in SQLite to prevent lost updates; `WAL` mode + `synchronous=FULL` + bounded `SQLITE_BUSY` retry cleanly balances safety and responsiveness.
- **Financial Precision:** Avoiding floating-point types end-to-end (including disabling Jackson `ACCEPT_FLOAT_AS_INT` and using `BigInteger` for multi-row ledger totals) eliminates an entire class of rounding and overflow bugs.
- **Verification Discipline:** Explicit negative/rollback tests (including trigger-aborted mid-transaction rollbacks in `TransferWorkflowRollbackAndUnitTest`) and isolated test configs (`@TempDir`) proved far more reliable than happy-path testing alone.
- **AI + Skills + Second Brain:** Grounding AI prompts in curated `brain/resources/` notes and repeatable `SKILL.md` checklists reduced architectural drift, while human/automated audits remained indispensable to catch subtle edge cases.

### Individual Reflections
- **Samudrala Hasini (`BT2024113`):** Working on user registration, API-key authentication, wallet ownership, and balance retrieval showed me how much the rest of the ledger depends on getting identity and access boundaries right early on. Designing the `flw_<userId>.<secret>` key flow made it clear why raw credentials must never be stored or returned more than once, and why ownership checks belong cleanly at the API and service boundary. Connecting the user and wallet flows with the ledger and transfer modules also reinforced how important consistent UUID identifiers and clear error contracts are across a multi-module backend.
- **Perla Brinda (`IMT2024013`):** Designing the database schema and ledger model helped me understand why digital wallets rely on append-only double-entry records rather than just updating a balance column. Representing every funding, transfer, and reversal as balanced debit and credit entries made it much easier to reason about consistency, immutability triggers, and reconciliation checks. I also learned how small schema and data-type decisionsâ€”like storing integer minor units and tracking hash-chain linksâ€”directly affect the accuracy of the entire accounting trail.
- **Pasham Godha (`BT2024082`):** Focusing on transfers and concurrency taught me how quickly simultaneous requests can break naive balance checks and create duplicate transfers or overdrafts. Implementing and testing idempotency keys alongside SQLite's `BEGIN IMMEDIATE` write locking showed how transaction boundaries and request fingerprinting work together to keep balances safe under race conditions. Running multi-threaded tests and live concurrent browser bursts also made the difference between assuming locking works and actually observing competing requests serialize cleanly.

---

## 10. Limitations and Future Work

### Current Limitations
- **Single-Instance Architecture:** SQLite single-writer locking and the in-memory `RateLimitService` (`ConcurrentHashMap`) restrict deployment to one server instance; rate-limit counters reset on restart.
- **Local Tamper-Checkpoint Trust Boundary:** `integrity_checkpoints` is stored inside the same SQLite file, so an attacker replacing the entire database file with an older valid snapshot cannot be detected without an external checkpoint anchor.
- **Functional Scope Constraints:** Supports `INR` and `USD` (scale 2) only with no FX conversion; supports full reversals only (no partial reversals); lacks list-all-wallets and list-all-transfers endpoints (the UI tracks session wallets/transfers in memory).
- **Operational & Documentation Gaps:** `TBD-04` (idempotency retention) and `TBD-07` (demo-funding cap/reset) remain deferred; `GlobalExceptionHandler.handleUnexpected` does not log unexpected `500` exceptions; `Financial_Ledger_Digital_Wallet_SRS_v1.3.pdf` has not been regenerated to incorporate `docs/srs-change-record.md` (`CR-1`â€“`CR-3`); GitHub Issues remain unlinked; under the current code freeze, recent local changes (web UI, `docs/architecture.md` UML diagrams, `skills/`, `tests/`, `docs/testing.md`, `docs/defects.md`, `docs/traceability.md`, and this report) remain uncommitted in the local working tree and have not been pushed for a fresh cloud GitHub Actions run.

### Future Work
- **Post-Freeze Repository & Submission Administration:** Once the code freeze is lifted or when separately permitted, handle Git commits/pushes, human PR review, cloud GitHub Actions verification, and `v1.0.0` release tagging separately.
- Regenerate the SRS PDF from source to fold in `CR-1`â€“`CR-3`, and record standalone execution transcripts for `brain-ingest` and `brain-refine` if formal per-run logs are desired.
- Add structured error logging in `GlobalExceptionHandler.handleUnexpected` and dedicated `MockMvc` coverage for `SecurityConfig.STATIC_UI_PATHS`.
- Support horizontal scaling (e.g., PostgreSQL + Redis rate limiting), external checkpoint anchoring, idempotency TTL cleanup (`TBD-04`), and optional read-only list endpoints for the web UI.
