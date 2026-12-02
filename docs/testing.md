# Testing Strategy & Verification Report (`docs/testing.md`)

- **Project:** Financial Ledger & Digital Wallet API
- **Source baseline:** SRS v1.3 (`brain/srs/Financial_Ledger_Digital_Wallet_SRS_v1.3.pdf`)
- **Last verified run:** 2026-12-02

---

## 1. Testing Overview and Objectives

The testing suite validates functional correctness (`FR-1` through `FR-5`), concurrency safety (`BEGIN IMMEDIATE` serialization, zero overdrafts, idempotent replay), ledger immutability and tamper detection (SQLite triggers, SHA-256 hash chain, HMAC-SHA-256 checkpoint), exact integer monetary precision (64-bit minor units, `BigInteger` reconciliation aggregates), security enforcement (`X-User-API-Key`, `X-Admin-API-Key`, ownership `403`, rate limiting `429`), and clean rollback behavior.

---

## 2. Tools and Environment

- **Language & Runtime:** Java 21 (`21.0.9`)
- **Framework:** Spring Boot `4.1.2` (`spring-boot-starter-webmvc`, `spring-boot-starter-security`, `spring-boot-starter-jdbc`, `spring-boot-starter-validation`)
- **Database:** SQLite via `org.xerial:sqlite-jdbc:3.51.3.0` (WAL mode, `foreign_keys = ON`, `synchronous = FULL`, `busy_timeout = 5000`)
- **Test Frameworks:** JUnit 5 (`org.junit.jupiter`), Spring `MockMvc` with `springSecurity()`, `CountDownLatch` + `ExecutorService` for multi-threaded concurrency tests
- **Build & CI Tools:** Maven Wrapper (`.\mvnw.cmd` / `./mvnw`), Python `ci_checks.py` (`.github/scripts/ci_checks.py`), GitHub Actions (`.github/workflows/ci.yml`)

---

## 3. Test Database Configuration

Automated tests **never** read `ADMIN_API_KEY` or `LEDGER_HMAC_SECRET` from process environment variables and **never** touch `./data/financial_ledger.db` or `./target/demo_ui.db`.

- **Default test properties:** `src/test/resources/application.properties` shadows `src/main/resources/application.properties` on the test classpath, configuring `spring.datasource.url=jdbc:sqlite:./target/test-data/test_ledger.db`, a test-only `app.admin-api-key`, and a test-only 32-byte zero Base64 `app.ledger-hmac-secret`.
- **Per-class / per-test `@TempDir` isolation:** `AdminIntegrityAndReconciliationTest`, `AuditRegressionIntegrationTest`, `MaxAmountValidationIntegrationTest`, `RateLimitIntegrationTest`, and `TransferWorkflowRollbackAndUnitTest` override `spring.datasource.url` via `@DynamicPropertySource` using JUnit `@TempDir` databases.

---

## 4. Unit Testing Strategy

Unit tests target deterministic domain and cross-cutting components without requiring live HTTP sockets:
- Request fingerprint determinism and single-field sensitivity (`TransferService.computeFingerprint`)
- Double-entry ledger balance validation (`LedgerRepository.validateBalanced`)
- Exception-to-HTTP mapping for `SQLITE_BUSY` contention (`GlobalExceptionHandler.handleBusy` returning `503` + `Retry-After: 1`)
- Canonical entry encoding, SHA-256 chain hashing, and HMAC-SHA-256 checkpointing (`LedgerHashChainService`)
- Thread-safe fixed-window rate-limit counters (`RateLimitService`)

---

## 5. Integration Testing Strategy

Integration tests exercise the full Spring application context, security filter chain (`ApiKeyAuthFilter`, `RateLimitFilter`), JSON binding (`StrictJsonNumbersConfig`), controllers, services, repositories, `SqliteTransactionExecutor`, and SQLite database/triggers via `MockMvc` and `DataSource`:
- Schema initialization, SQLite PRAGMAs, idempotent startup, and `BEFORE UPDATE` / `BEFORE DELETE` immutability triggers (`DatabaseAndLedgerCoreTest`)
- User registration, salted API key verification, wallet CRUD, and admin funding (`ApiMilestoneIntegrationTest`)
- Transfer validation, idempotency replay/conflict/user-scoping, and trigger-injected mid-transaction rollbacks (`TransferAndConcurrencyIntegrationTest`, `TransferWorkflowRollbackAndUnitTest`)
- Reversals, paginated chronological ledger history, integrity tampering, and exact `BigInteger` reconciliation (`ReversalAndLedgerHistoryIntegrationTest`, `AdminIntegrityAndReconciliationTest`, `AuditRegressionIntegrationTest`)

---

## 6. System Testing Strategy

End-to-end system flows covering `FR-1` through `FR-5` are verified in two complementary ways:
1. **Automated MockMvc + Multi-Threaded System Tests:** `CountDownLatch` + `ExecutorService` parallel HTTP-level workflows exercising concurrent duplicate `Idempotency-Key` requests, concurrent overdraft races, and concurrent reversal attempts across independent JDBC connections.
2. **Live Disposable-DB End-to-End Verification (`skills/simulate-transfer/SKILL.md` & `skills/local-check/SKILL.md`):** Executed against a running Spring Boot JAR on dedicated disposable SQLite files (`target/stage4-demo/simulate_transfer.db` on 2026-11-29 and `target/stage3-eval/simulate_eval.db` on 2026-12-02) as well as live browser UI testing (2026-12-02 on `target/demo-ui/demo.db`).

---

## 7. Negative Testing Strategy

Negative test cases confirm fail-closed behavior and zero partial writes on invalid inputs or business-rule violations:
- Invalid usernames, duplicate usernames (`409 DUPLICATE_USERNAME`), duplicate wallets (`409 DUPLICATE_WALLET`), unsupported currencies (`400 UNSUPPORTED_CURRENCY`), currency mismatches (`400 CURRENCY_MISMATCH`)
- Zero/negative/over-cap/`Long.MAX_VALUE` amounts (`400 INVALID_AMOUNT`), decimal amounts like `10.5` (`400 VALIDATION_ERROR`), literal JSON `null` bodies (`400 VALIDATION_ERROR`)
- Insufficient funds (`409 INSUFFICIENT_FUNDS`, verified not cached as idempotent success), idempotency key payload mismatch (`409 IDEMPOTENCY_CONFLICT`), reversing an already-reversed transfer or a reversal transfer (`409 TRANSFER_NOT_REVERSIBLE`)
- Tampered `entry_hash`, `previous_hash`, `checkpoint_mac`, `stored_balance_minor`, and `debit_minor` detected as `FAIL` without modifying data

---

## 8. Security Testing Strategy

Security tests verify authentication, authorization, secret protection, and throttling:
- Missing, malformed, or wrong-secret `X-User-API-Key` -> `401 INVALID_API_KEY`; raw API key never persisted in `users.api_key_hash` (`NFR-6`)
- Missing or wrong `X-Admin-API-Key` on `/admin/ledger-integrity` and `/admin/reconciliation` -> `401 INVALID_API_KEY`
- Cross-user ownership checks (`403 FORBIDDEN`) on wallet creation, wallet lookup, transfer initiation, transfer retrieval, transfer reversal, and ledger history (`NFR-7`)
- IP-scoped public/admin/auth-failure rate limiting and per-user transfer rate limiting (`429 RATE_LIMIT_EXCEEDED` + `Retry-After`) while keeping `GET /health` exempt

---

## 9. Detailed Test Case Table (43 Automated JUnit Tests)

All 43 automated tests below were executed in the final verification run on **2026-12-02** (`.\mvnw.cmd -o "-Daether.syncContext.named.factory=rwlock-local" "-DargLine=-javaagent:C:\Users\hasin\.m2\repository\net\bytebuddy\byte-buddy-agent\1.18.15\byte-buddy-agent-1.18.15.jar" test`).

| Test ID | Requirement | Test description | Expected result | Actual result | Status |
|---|---|---|---|---|---|
| `TC-01` | `NFR-4`, System | `FinancialLedgerApiApplicationTests.contextLoads` — Spring context boot smoke test | Context initializes cleanly | Passed (0.024 s class total) | PASS |
| `TC-02` | `FR-3.2`, `ADR-001`, `ADR-003` | `DatabaseAndLedgerCoreTest.schemaAndPragmasInitializedCorrectly` — Verify WAL mode, FK=ON, synchronous=FULL, busy_timeout=5000, and INR/USD system accounts | All PRAGMAs and system accounts match ADR-003/ADR-005 | Passed in 2026-12-02 run | PASS |
| `TC-03` | `ADR-005` | `DatabaseAndLedgerCoreTest.databaseInitializationIsIdempotent` — Re-run `DatabaseInitializer.initialize()` twice | Exactly 2 `SYSTEM_FUNDING` accounts remain, no errors | Passed in 2026-12-02 run | PASS |
| `TC-04` | `FR-2.4`, `FR-3.3` | `DatabaseAndLedgerCoreTest.writeRollbackLeavesNoPartialChanges` — Throw inside `executeWrite` after inserts | Transaction rolls back; 0 partial rows added | Passed in 2026-12-02 run | PASS |
| `TC-05` | `FR-4.1` | `DatabaseAndLedgerCoreTest.immutabilityTriggersRejectUpdateAndDeleteOnLedgerTables` — Attempt UPDATE/DELETE on `ledger_entries` and `ledger_transactions` | All 4 mutations throw `SQLException` | Passed in 2026-12-02 run | PASS |
| `TC-06` | `FR-4.2`, `FR-4.4`, `ADR-004` | `DatabaseAndLedgerCoreTest.canonicalHashChainAndCheckpointAreDeterministic` — Verify canonical encoding, SHA-256 entry hash, and HMAC-SHA-256 MAC | Deterministic 32-byte hash and 32-byte MAC | Passed in 2026-12-02 run | PASS |
| `TC-07` | SRS §3.3 | `ApiMilestoneIntegrationTest.healthEndpointIsPublicAndReturnsUp` — Unauthenticated `GET /health` | `200 OK` with `{"status":"UP"}` | Passed in 2026-12-02 run | PASS |
| `TC-08` | `FR-1.1`, `NFR-6` | `ApiMilestoneIntegrationTest.userRegistrationValidationDuplicateAndAuthenticationEnforced` — Register user, check salted hash, test duplicates (`409`), bad usernames (`400`), bad/missing keys (`401`) | `201` with `flw_<id>.<secret>`, hash != plaintext, `409`/`400`/`401` enforced | Passed in 2026-12-02 run | PASS |
| `TC-09` | `FR-1.2`, `FR-1.3`, `FR-1.5`, `NFR-7`, `BR-1` | `ApiMilestoneIntegrationTest.walletCreationAndLookupByUsernameAndUuidWithOwnershipAndValidation` — Create/lookup wallets by username & UUID, test duplicate (`409`), unsupported currency (`400`), ownership (`403`) | `201` balance `0`, `200` lookups, `409`/`400`/`404`/`403` enforced | Passed in 2026-12-02 run | PASS |
| `TC-10` | `FR-1.4`, `BR-4` | `ApiMilestoneIntegrationTest.adminFundingUpdatesBalanceDoubleEntryLedgerHashChainAndCheckpoint` — `POST /admin/funding` + auth/validation errors | `200`, balanced double-entry rows, updated balance & checkpoint | Passed in 2026-12-02 run | PASS |
| `TC-11` | `FR-2.1`, `FR-2.3`, `FR-2.4` | `TransferAndConcurrencyIntegrationTest.successfulTransferUpdatesBalancesLedgerHashChainAndCheckpoint` — Execute `POST /transfers` | `201`, source debited, dest credited, balanced entries, valid MAC | Passed in 2026-12-02 run | PASS |
| `TC-12` | `FR-2.7`, `BR-3` | `TransferAndConcurrencyIntegrationTest.insufficientFundsReturns409AndIsNotCachedAsIdempotentSuccess` — Fail with `409`, fund wallet, retry same key | `409 INSUFFICIENT_FUNDS`, then `201` on retry after funding | Passed in 2026-12-02 run | PASS |
| `TC-13` | `FR-2.1`, `FR-2.2`, `FR-2.8`, `FR-2.9`, `BR-2`, `NFR-3` | `TransferAndConcurrencyIntegrationTest.validationAuthAndOwnershipFailuresOnTransfer` — Test `401`, `403`, `0` amount (`400`), self-transfer (`400`), `EUR` (`400`), currency mismatch (`400`), bad idempotency keys (`400`) | All invalid requests rejected with expected `4xx` codes | Passed in 2026-12-02 run | PASS |
| `TC-14` | `FR-2.5` | `TransferAndConcurrencyIntegrationTest.idempotencyReplayConflictCaseSensitivityAndUserScoping` — Replay same key, mismatch payload, case sensitivity, different user | Replay `200` + `Idempotent-Replayed: true`, conflict `409`, distinct user/case `201` | Passed in 2026-12-02 run | PASS |
| `TC-15` | `FR-2.6`, `FR-3.5` | `TransferAndConcurrencyIntegrationTest.concurrentDuplicateRequestsCreateOnlyOneTransfer` — Multi-threaded simultaneous same-key `POST /transfers` | Exactly one `201`, remaining `200` replays, single debit | Passed in 2026-12-02 run | PASS |
| `TC-16` | `FR-3.1`, `FR-3.2`, `FR-3.3`, `FR-3.5`, `NFR-1`, `BR-3` | `TransferAndConcurrencyIntegrationTest.concurrentTransfersPreventOverdrafts` — Multi-threaded distinct-key overdraft race | Excess transfers rejected with `409 INSUFFICIENT_FUNDS`; zero negative balance | Passed in 2026-12-02 run | PASS |
| `TC-17` | `FR-2.9`, `NFR-7` | `TransferAndConcurrencyIntegrationTest.transferRetrievalEnforcesOwnership` — `GET /transfers/{id}` for source, dest, third party, nonexistent | `200` for source & dest; `403` for third party; `404` missing | Passed in 2026-12-02 run | PASS |
| `TC-18` | `FR-3.3` | `TransferAndConcurrencyIntegrationTest.transferWriteRollbackLeavesNoPartialChanges` — Abort inside `executeWrite` during transfer | Zero partial transfers/ledger rows persisted | Passed in 2026-12-02 run | PASS |
| `TC-19` | `FR-2.4` | `TransferWorkflowRollbackAndUnitTest.realTransferWorkflowRollbackLeavesZeroPartialState` — Inject DB trigger aborting `idempotency_records` insert mid-`TransferService.createTransfer` | `IllegalStateException`; all tables and balances roll back cleanly | Passed in 2026-12-02 run | PASS |
| `TC-20` | `FR-2.7` | `TransferWorkflowRollbackAndUnitTest.fingerprintIsDeterministicAndSensitiveToEveryField` — Unit test `TransferService.computeFingerprint` | Deterministic 32-byte hash; changes when any of 5 fields changes | Passed in 2026-12-02 run | PASS |
| `TC-21` | `FR-4.2` | `TransferWorkflowRollbackAndUnitTest.ledgerAccountingValidationRejectsInvalidAndUnbalancedDrafts` — Unit test `LedgerRepository.validateBalanced` | Rejects null/empty/mixed-currency/zero/negative/unbalanced; accepts balanced | Passed in 2026-12-02 run | PASS |
| `TC-22` | `FR-3.4`, `NFR-2` | `TransferWorkflowRollbackAndUnitTest.databaseBusyMapsTo503WithRetryAfterHeader` — Unit test `GlobalExceptionHandler.handleBusy` | `503 SERVICE_UNAVAILABLE` with `Retry-After: 1` | Passed in 2026-12-02 run | PASS |
| `TC-23` | `FR-4.5`, `FR-4.6`, `BR-5` | `ReversalAndLedgerHistoryIntegrationTest.successfulReversalCreatesCompensatingEntriesRestoresBalancesAndPreservesOriginalEntries` — Reverse completed transfer, re-reverse, reverse reversal | `201` compensating `REVERSAL`, balances restored, original `REVERSED`, repeat `409` | Passed in 2026-12-02 run | PASS |
| `TC-24` | `FR-4.5`, `NFR-7` | `ReversalAndLedgerHistoryIntegrationTest.reversalAccessControlValidationAndInsufficientDestinationFunds` — Reversal auth (`401`/`403`), bad/missing UUID (`400`/`404`), insufficient dest funds (`409`) | All access/validation/balance checks enforced | Passed in 2026-12-02 run | PASS |
| `TC-25` | `FR-3.3`, `FR-4.5` | `ReversalAndLedgerHistoryIntegrationTest.reversalRollbackLeavesNoPartialChanges` — Abort mid-reversal write | Original transfer stays `COMPLETED`, balances unchanged | Passed in 2026-12-02 run | PASS |
| `TC-26` | `FR-4.6` | `ReversalAndLedgerHistoryIntegrationTest.concurrentReversalAttemptsCreateOnlyOneReversal` — 4 threads race `POST /transfers/{id}/reversal` | Exactly 1 `201` and 3 `409` | Passed in 2026-12-02 run | PASS |
| `TC-27` | `FR-4.7` | `ReversalAndLedgerHistoryIntegrationTest.ledgerHistoryPaginationOrderingValidationOwnershipAndReversalIntegrity` — Chronological `cursor`/`limit` pagination, clamp >100, validation/auth | Ascending `sequenceNo`, exclusive `cursor`, clamped max `100`, `nextCursor` accurate | Passed in 2026-12-02 run | PASS |
| `TC-28` | `FR-4.3`, `FR-5`, `NFR-6` | `AdminIntegrityAndReconciliationTest.adminAuthenticationEnforcedOnIntegrityAndReconciliation` — Missing/wrong `X-Admin-API-Key` | `401 INVALID_API_KEY` on both endpoints | Passed in 2026-12-02 run | PASS |
| `TC-29` | `FR-4.3`, `FR-5.4` | `AdminIntegrityAndReconciliationTest.emptyLedgerPassesIntegrityAndReconciliationAndIsReadOnly` — Empty ledger integrity & reconciliation | Both return `200 PASS`, 0 entries/wallets | Passed in 2026-12-02 run | PASS |
| `TC-30` | `FR-4.3`, `FR-5.1`, `FR-5.3`, `FR-5.4` | `AdminIntegrityAndReconciliationTest.validMultiCurrencyLedgerPassesIntegrityAndReconciliation` — Multi-currency INR + USD integrity & reconciliation | `PASS`, 8 entries, INR 15000/USD 5000 balanced, 3/3 wallets matched, read-only | Passed in 2026-12-02 run | PASS |
| `TC-31` | `FR-4.3` | `AdminIntegrityAndReconciliationTest.integrityDetectsEntryTamperingBrokenPreviousHashAndInvalidCheckpoint` — Corrupt `entry_hash` seq 2, then `previous_hash` seq 1 | `FAIL`, `chainValid: false`, `earliestMismatchSequence` reports `2` then `1` | Passed in 2026-12-02 run | PASS |
| `TC-32` | `FR-4.4` | `AdminIntegrityAndReconciliationTest.integrityDetectsInvalidCheckpointMac` — Corrupt `checkpoint_mac` | `FAIL`, `chainValid: true`, `checkpointValid: false` | Passed in 2026-12-02 run | PASS |
| `TC-33` | `FR-5.1`, `FR-5.2`, `FR-5.3` | `AdminIntegrityAndReconciliationTest.reconciliationDetectsStoredBalanceMismatchAndDebitCreditMismatchWithoutModifyingData` — Corrupt wallet balance & ledger debit | `FAIL`, `balanced: false`, 1 unbalanced tx, 1 discrepancy `differenceMinor=2345`, read-only | Passed in 2026-12-02 run | PASS |
| `TC-34` | `FR-1.4`, `FR-2.8`, `NFR-3`, `DEF-08` | `MaxAmountValidationIntegrationTest.fundingAndTransferRespectMaxAmountAndRejectOverflowValues` — Reject > `100_000_000_000L` and `Long.MAX_VALUE`; accept exact max | Over-cap rejected (`400 INVALID_AMOUNT`), exact cap accepted | Passed in 2026-12-02 run | PASS |
| `TC-35` | `NFR-5`, `DEF-09` | `RateLimitIntegrationTest.publicRegistrationEnforcesIpLimitAndHealthRemainsExempt` — Exceed public IP registration limit | 4th `POST /users` returns `429 RATE_LIMIT_EXCEEDED` + `Retry-After`; `/health` `200` | Passed in 2026-12-02 run | PASS |
| `TC-36` | `NFR-5`, `DEF-09` | `RateLimitIntegrationTest.transferRateLimitIsScopedPerAuthenticatedUser` — Per-user transfer rate limit | Alice 3rd transfer `429`; Bob still succeeds (`201`) | Passed in 2026-12-02 run | PASS |
| `TC-37` | `NFR-5`, `NFR-6`, `DEF-09` | `RateLimitIntegrationTest.adminAndFailedAuthEndpointsEnforceStricterLimits` — Admin & failed-auth IP throttle | 3rd call returns `429 RATE_LIMIT_EXCEEDED` + `Retry-After` | Passed in 2026-12-02 run | PASS |
| `TC-38` | `NFR-5`, `DEF-09` | `RateLimitIntegrationTest.rateLimitServiceIsThreadSafeUnderConcurrentLoad` — 16 threads race 5-permit bucket | Exactly 5 allowed, 11 blocked with `retryAfterSeconds >= 1` | Passed in 2026-12-02 run | PASS |
| `TC-39` | `NFR-5`, `DEF-12` | `AuditRegressionIntegrationTest.literalNullJsonBodiesReturn400ValidationErrorWithoutPartialState` — Literal JSON `null` to `/admin/funding` & `/transfers` | Both return `400 VALIDATION_ERROR`; zero DB changes | Passed in 2026-12-02 run | PASS |
| `TC-40` | `NFR-3`, `DEF-08` | `AuditRegressionIntegrationTest.cumulativeFundingAndTransferDestinationOverflowRollBackCompletely` — `5e18 + 5e18 > Long.MAX_VALUE` on funding & transfer dest | `400 INVALID_AMOUNT`; complete rollback | Passed in 2026-12-02 run | PASS |
| `TC-41` | `NFR-3`, `FR-4.5`, `DEF-11` | `AuditRegressionIntegrationTest.reversalBalanceOverflowRejectsAndLeavesZeroPartialChanges` — Reversal causing source `> Long.MAX_VALUE` | `400 INVALID_AMOUNT`; original transfer remains `COMPLETED` | Passed in 2026-12-02 run | PASS |
| `TC-42` | `FR-5.1`, `DEF-13` | `AuditRegressionIntegrationTest.reconciliationReportsExactTotalsBeyondInt64AndModifiesNothing` — Debit `SYSTEM_FUNDING_INR` `1e19 > Long.MAX_VALUE` | `200 PASS`, exact `10000000000000000000` totals via `BigInteger`, read-only | Passed in 2026-12-02 run | PASS |
| `TC-43` | `FR-2.8`, `NFR-3`, `DEF-15` | `AuditRegressionIntegrationTest.decimalMonetaryAmountsAreRejectedWithoutAnyStateChange` — Send `amountMinor: 10.5` to `/admin/funding` & `/transfers` | Both return `400 VALIDATION_ERROR`; balances & ledger unchanged | Passed in 2026-12-02 run | PASS |

---

## 10. Expected and Actual Results (Automated vs. Historical Live Demonstrations)

### 10.1 Automated Suite (Final Run: 2026-12-02)
- **Command:** `.\mvnw.cmd -o "-Daether.syncContext.named.factory=rwlock-local" "-DargLine=-javaagent:C:\Users\hasin\.m2\repository\net\bytebuddy\byte-buddy-agent\1.18.15\byte-buddy-agent-1.18.15.jar" test` *(offline/rwlock-local/javaagent flags used to satisfy local sandbox file-lock and attach constraints; zero test code modified)*
- **Result:** **43 passed, 0 failed, 0 errors, 0 skipped** (`BUILD SUCCESS`).
- **Compiler lint verification (`DEF-14`):** `.\mvnw.cmd -o "-Daether.syncContext.named.factory=rwlock-local" -X compile` confirmed `compilerArgs = [-Xlint:unchecked, -Xlint:deprecation]` and `BUILD SUCCESS`.
- **Package build:** `.\mvnw.cmd -o "-Daether.syncContext.named.factory=rwlock-local" package -DskipTests` -> `BUILD SUCCESS` (`target/financial-ledger-api-0.0.1-SNAPSHOT.jar`).

### 10.2 Live Manual & UI Demonstrations (Distinct from Automated JUnit Tests)
- **2026-11-29 (Stage 4 local review on disposable `target/stage4-demo/demo_ledger.db`):** Demonstrated user registration (`201`), wallet creation (`201`), funding (`200`), transfers (`201`), replay (`200`), concurrent same-key `[200, 201]`, concurrent overdraft `[201, 409]`, reversal + duplicate reversal (`409`), integrity (`PASS`), and reconciliation (`PASS`).
- **2026-12-02 (Live Browser UI verification on disposable `./target/demo_ui.db` at `http://localhost:8080/`):** Verified via `Promise.all` in the web UI (`alice_demo`, `bob_demo`):
  - Same-key concurrency (`5` simultaneous requests, `5000` minor): `1` `201` original and `4` `200` idempotent replays, source wallet debited once.
  - Overdraft race (`5` simultaneous requests of `15000` minor each): `2` `201` successful transfers and `3` `409 INSUFFICIENT_FUNDS` rejections, leaving Alice with `10,000` minor units (`₹100`) and Bob with `40,000` minor units (`₹400`).
  - `GET /admin/ledger-integrity`: `PASS` (`10` ledger entries).
  - `GET /admin/reconciliation`: `PASS` (`2/2` wallets matched, `INR` `90,000` debits and `90,000` credits balanced, zero unbalanced transactions, zero wallet discrepancies).

---

## 11. Execution Summary

| Verification Type | Date | Scope | Outcome |
|---|---|---|---|
| Historical JUnit run (pre-audit-2) | 2026-11-28 | 41 tests | 41 passed, 0 failed |
| Historical Stage 4 JUnit + Skill run | 2026-11-29 | 43 tests + `local-check` + `simulate-transfer` + `brain-query` | 43/43 passed; all 3 skills passed |
| **Final JUnit test suite** | **2026-12-02** | **All 10 test classes (43 methods)** | **43 passed, 0 failed, 0 skipped** |
| **Final CI repository script** | **2026-12-02** | `python .github/scripts/ci_checks.py` | **PASSED** |
| **Final JAR package build** | **2026-12-02** | `mvnw package -DskipTests` | **BUILD SUCCESS** |

---

## 12. Skill Evaluation Results

See also `brain/projects/skill-evaluations.md`:
- **`local-check` (`skills/local-check/SKILL.md`):** **Pass** — executed on 2026-11-29 (`target/stage4-demo/demo_ledger.db`) and re-executed on 2026-12-02 (`target/stage3-eval/simulate_eval.db`, port `18082`): 43/43 tests passed, JAR built, `GET /health` returned `200 {"status":"UP"}`, clean shutdown.
- **`simulate-transfer` (`skills/simulate-transfer/SKILL.md`):** **Pass (14-Step E2E)** — executed on 2026-11-29 and re-executed end-to-end on 2026-12-02 against `target/stage3-eval/simulate_eval.db` (`port 18082`): `sim_alice_s3`/`sim_bob_s3` registered (`201`), wallets created (`0`), funded `10000`, transfer `4000` (`201`), replay (`200`, `Idempotent-Replayed: true`), concurrent same-key `2000` (`[200, 201]`), concurrent overdraft `2x3000` (`[201, 409]`), final balances `1000`/`9000`, reconciliation `200 PASS` (`19000` INR balanced).
- **`brain-query` (`skills/brain/brain-query/SKILL.md`):** **Pass** — structure validated via `ci_checks.py`; live Stage 4 query passed on 2026-11-29 with cited `brain/resources/` notes.
- **`brain-refine` (`skills/brain/brain-refine/SKILL.md`):** **Structure Pass (Applied in Review Alignment)** — structure validated via `ci_checks.py`; applied during Stage 2/3 documentation alignment (`stage-reviews.md`, `defect-log.md`, `brain/index.md`); no separate standalone output log beyond `stage-reviews.md`.
- **`brain-ingest` (`brain/skills/brain-ingest/SKILL.md`):** **Structure Pass; Standalone E2E Evaluation Not Logged** (`api-key-authentication.md` authored using its template).

---

## 13. Known Limitations

- **Single-instance SQLite & In-Memory Rate Limiter:** SQLite WAL and `RateLimitService` (`ConcurrentHashMap`) target single-node deployment; rate-limit counters reset on restart.
- **Historical `JsonNode.asText()` deprecation warnings in tests:** Test compilation emits deprecation warnings for Jackson 3 `JsonNode.asText()` in existing test files (`src/main` compiles with 0 warnings).
- **Cloud GitHub Actions Run Pending Push:** `.github/workflows/ci.yml` has been verified locally step-by-step, while a fresh cloud GitHub Actions run requires pushing the current branch to GitHub.
