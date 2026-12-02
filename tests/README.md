# Automated Test Suite Guide (`tests/README.md`)

This document describes the automated test suite for the **Financial Ledger & Digital Wallet API** (`com.finledger.api`).

---

## 1. Why Java Tests Remain Under `src/test/java`

Maven's standard directory layout requires Java test sources to live under `src/test/java/` and test classpath resources under `src/test/resources/`. Moving Java test classes outside `src/test/java/` would break:

- `./mvnw test` / `.\mvnw.cmd test` Surefire discovery.
- `@SpringBootTest` classpath scanning for `FinancialLedgerApiApplication` and `src/test/resources/application.properties` shadowing `src/main/resources/application.properties`.
- `.github/workflows/ci.yml` continuous integration steps.

All automated tests therefore remain in `src/test/java/com/finledger/api/`, while this `tests/README.md` serves as the Stage 3 test index and execution guide.

---

## 2. Test Class Organization (43 `@Test` Methods Across 10 Classes)

| Test Class | `@Test` Count | Primary Scope |
|---|---|---|
| `FinancialLedgerApiApplicationTests` | 1 | Spring application context smoke test (`contextLoads`) |
| `DatabaseAndLedgerCoreTest` | 5 | SQLite PRAGMAs, idempotent initialization, rollback atomicity, immutability triggers, deterministic SHA-256/HMAC-SHA-256 |
| `ApiMilestoneIntegrationTest` | 4 | Public `/health`, registration & API-key auth (`FR-1.1`, `NFR-6`), wallet creation/lookup/ownership (`FR-1.2`, `FR-1.3`), admin funding (`FR-1.4`) |
| `TransferAndConcurrencyIntegrationTest` | 8 | Transfers, insufficient funds, validation/auth/ownership, idempotency replay/conflict/scoping, multi-threaded duplicate & overdraft concurrency, retrieval ownership, rollback |
| `TransferWorkflowRollbackAndUnitTest` | 4 | Real `TransferService.createTransfer` trigger-aborted rollback, `computeFingerprint` unit test, `LedgerRepository.validateBalanced` unit test, `GlobalExceptionHandler` `503 Retry-After: 1` unit test |
| `ReversalAndLedgerHistoryIntegrationTest` | 5 | Compensating reversals (`FR-4.5`), reversal access control/insufficient destination funds, rollback, concurrent once-only reversal (`FR-4.6`), chronological keyset ledger pagination (`FR-4.7`) |
| `AdminIntegrityAndReconciliationTest` | 6 | Admin auth enforcement, empty ledger read-only checks, multi-currency integrity & reconciliation, entry/previous-hash/checkpoint tampering detection, balance/debit-credit mismatch detection |
| `MaxAmountValidationIntegrationTest` | 1 | `app.max-transaction-amount-minor` upper bound and `Long.MAX_VALUE` rejection on funding & transfers |
| `RateLimitIntegrationTest` | 4 | Public IP rate limiting & `/health` exemption, per-user transfer rate limiting, admin & failed-auth throttling (`429`), `RateLimitService` thread-safety unit concurrency test |
| `AuditRegressionIntegrationTest` | 5 | Literal JSON `null` bodies (`400`), cumulative funding/transfer overflow rollback, reversal balance overflow rollback, exact `BigInteger` reconciliation beyond `Long.MAX_VALUE`, decimal JSON amount rejection (`10.5` -> `400`) |

---

## 3. Coverage by Test Type

- **Unit Tests:**
  - `TransferWorkflowRollbackAndUnitTest.fingerprintIsDeterministicAndSensitiveToEveryField`
  - `TransferWorkflowRollbackAndUnitTest.ledgerAccountingValidationRejectsInvalidAndUnbalancedDrafts`
  - `TransferWorkflowRollbackAndUnitTest.databaseBusyMapsTo503WithRetryAfterHeader`
  - `DatabaseAndLedgerCoreTest.canonicalHashChainAndCheckpointAreDeterministic`
  - `RateLimitIntegrationTest.rateLimitServiceIsThreadSafeUnderConcurrentLoad`
- **Integration Tests:**
  - Database/JDBC/trigger tests in `DatabaseAndLedgerCoreTest`
  - Full Spring Boot + MockMvc + SQLite HTTP workflow tests across `ApiMilestoneIntegrationTest`, `TransferAndConcurrencyIntegrationTest`, `ReversalAndLedgerHistoryIntegrationTest`, `AdminIntegrityAndReconciliationTest`, `MaxAmountValidationIntegrationTest`, `RateLimitIntegrationTest`, and `AuditRegressionIntegrationTest`
- **System / End-to-End Tests (`FR-1` through `FR-5`):**
  - End-to-end API flows via `MockMvc` with `springSecurity()` applied across registration, wallet creation, admin funding, idempotent transfers, multi-threaded concurrent transfers (`CountDownLatch` + `ExecutorService`), reversals, ledger pagination, hash-chain verification, and double-entry reconciliation.
  - Complemented by live multi-step HTTP verification via `skills/simulate-transfer/SKILL.md` on a dedicated disposable database.
- **Negative Tests:**
  - Invalid usernames, unsupported currencies, negative/zero/over-max/decimal amounts, literal JSON `null` bodies, insufficient funds (`409`), idempotency parameter mismatch (`409`), non-reversible transfers (`409`), malformed UUIDs/cursors/limits (`400`), trigger-induced rollbacks, and ledger tampering detection.
- **Security Tests:**
  - Salted API-key hashing (never plaintext), missing/malformed/wrong-secret `X-User-API-Key` (`401`), missing/wrong `X-Admin-API-Key` (`401`), cross-user ownership denial (`403`) on wallets/transfers/reversals/ledger entries, and rate limiting / failed-auth IP throttling (`429` + `Retry-After`).

---

## 4. `FR-1` to `FR-5` Test Mapping

| Requirement Group | Covered By (Actual Test Classes & Methods) |
|---|---|
| **FR-1** (User registration, wallets, zero init, admin funding, UUID & username lookup) | `ApiMilestoneIntegrationTest.userRegistrationValidationDuplicateAndAuthenticationEnforced`, `walletCreationAndLookupByUsernameAndUuidWithOwnershipAndValidation`, `adminFundingUpdatesBalanceDoubleEntryLedgerHashChainAndCheckpoint`; `MaxAmountValidationIntegrationTest.fundingAndTransferRespectMaxAmountAndRejectOverflowValues` |
| **FR-2** (Transfers, double-entry debit/credit, atomicity, `Idempotency-Key` replay/conflict/scoping, amount precision, auth/ownership) | `TransferAndConcurrencyIntegrationTest.successfulTransferUpdatesBalancesLedgerHashChainAndCheckpoint`, `insufficientFundsReturns409AndIsNotCachedAsIdempotentSuccess`, `validationAuthAndOwnershipFailuresOnTransfer`, `idempotencyReplayConflictCaseSensitivityAndUserScoping`, `transferRetrievalEnforcesOwnership`, `transferWriteRollbackLeavesNoPartialChanges`; `TransferWorkflowRollbackAndUnitTest.realTransferWorkflowRollbackLeavesZeroPartialState`, `fingerprintIsDeterministicAndSensitiveToEveryField`; `AuditRegressionIntegrationTest.literalNullJsonBodiesReturn400ValidationErrorWithoutPartialState`, `cumulativeFundingAndTransferDestinationOverflowRollBackCompletely`, `decimalMonetaryAmountsAreRejectedWithoutAnyStateChange` |
| **FR-3** (Concurrency safety, `BEGIN IMMEDIATE` write lock, rollback on contention/failure, `SQLITE_BUSY` -> `503`) | `TransferAndConcurrencyIntegrationTest.concurrentDuplicateRequestsCreateOnlyOneTransfer`, `concurrentTransfersPreventOverdrafts`; `DatabaseAndLedgerCoreTest.writeRollbackLeavesNoPartialChanges`; `TransferWorkflowRollbackAndUnitTest.databaseBusyMapsTo503WithRetryAfterHeader` |
| **FR-4** (DB immutability triggers, hash-chain fields, integrity check, HMAC checkpoint, reversals, once-only reversal, paginated ledger history) | `DatabaseAndLedgerCoreTest.immutabilityTriggersRejectUpdateAndDeleteOnLedgerTables`, `canonicalHashChainAndCheckpointAreDeterministic`; `ReversalAndLedgerHistoryIntegrationTest` (all 5 methods); `AdminIntegrityAndReconciliationTest.validMultiCurrencyLedgerPassesIntegrityAndReconciliation`, `integrityDetectsEntryTamperingBrokenPreviousHashAndInvalidCheckpoint`, `integrityDetectsInvalidCheckpointMac`; `AuditRegressionIntegrationTest.reversalBalanceOverflowRejectsAndLeavesZeroPartialChanges` |
| **FR-5** (Per-currency totals, per-transaction balance, stored vs ledger balance, consistent `BEGIN DEFERRED` snapshot) | `AdminIntegrityAndReconciliationTest.adminAuthenticationEnforcedOnIntegrityAndReconciliation`, `emptyLedgerPassesIntegrityAndReconciliationAndIsReadOnly`, `validMultiCurrencyLedgerPassesIntegrityAndReconciliation`, `reconciliationDetectsStoredBalanceMismatchAndDebitCreditMismatchWithoutModifyingData`; `AuditRegressionIntegrationTest.reconciliationReportsExactTotalsBeyondInt64AndModifiesNothing` |

---

## 5. How to Execute the Tests

From the repository root:

- **Windows (PowerShell):**
  ```powershell
  .\mvnw.cmd test
  ```
- **Linux / macOS:**
  ```bash
  ./mvnw test
  ```
- **Repository CI checks (YAML, Java float/double lint, secret scan, skill & Brain schema, wikilinks):**
  ```powershell
  python .github/scripts/ci_checks.py
  ```

---

## 6. Required Test Database Configuration

Tests **never** read `ADMIN_API_KEY` or `LEDGER_HMAC_SECRET` from the environment and **never** touch `./data/financial_ledger.db` or `./target/demo_ui.db`.

`src/test/resources/application.properties` shadows `src/main/resources/application.properties` on the test classpath:

```properties
spring.datasource.url=jdbc:sqlite:./target/test-data/test_ledger.db
app.admin-api-key=test-admin-secret-key-for-junit
# 32 zero bytes Base64-encoded (test placeholder only, never use in production)
app.ledger-hmac-secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
```

In addition, test classes that test database initialization, rate limits, overflow limits, rollbacks, or ledger tampering (`AdminIntegrityAndReconciliationTest`, `AuditRegressionIntegrationTest`, `MaxAmountValidationIntegrationTest`, `RateLimitIntegrationTest`, `ReversalAndLedgerHistoryIntegrationTest`, `TransferAndConcurrencyIntegrationTest`, `TransferWorkflowRollbackAndUnitTest`) override `spring.datasource.url` via `@DynamicPropertySource` using JUnit `@TempDir` ephemeral SQLite files so tests remain isolated from one another and from any demo database.
