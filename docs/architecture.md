# Architecture Overview — Financial Ledger & Digital Wallet API

- **Project:** Financial Ledger & Digital Wallet API
- **Document:** `docs/architecture.md`
- **Source baseline:** SRS v1.3
- **Status:** Accepted — aligned with ADR-001 through ADR-006 (2026-11-25)
- **Scope:** System context, component structure, data flow, ER diagram, and
  sequence diagrams. Does not cover detailed endpoint schemas (see
  `docs/design/`) or implementation code.

---

## 1. System context

The application is a backend REST API for a software engineering course. It
simulates a multi-currency digital wallet. It never holds real money.

```
┌────────────────────────────────────┐
│          HTTP Client               │
│ (curl / Postman / Web UI / tests)  │
└───────────────┬────────────────────┘
                │ HTTPS / HTTP
                ▼
┌────────────────────────────────────┐
│   Financial Ledger & Wallet API    │
│   Spring Boot 4.1.2 / Java 21      │
│                                    │
│   Controllers → Services →         │
│   Repositories → SQLite (JDBC)     │
└───────────────┬────────────────────┘
                │ JDBC
                ▼
┌────────────────────────────────────┐
│   SQLite database file             │
│   ./data/financial_ledger.db       │
│   WAL mode; foreign keys ON        │
└────────────────────────────────────┘
```

There is no external dependency, message queue, or separate auth service.
All state lives in a single SQLite file.

---

## 2. Technology choices

| Item | Decision | Rationale |
|---|---|---|
| Language | Java 21 | SRS §2.5 |
| Framework | Spring Boot 4.1.2 | SRS §2.5 |
| Database | SQLite | SRS §2.5; see ADR-001 |
| DB access | JDBC (no ORM) | SRS §2.5; avoids ORM auto-flush surprises in concurrent transactions |
| Journal mode | WAL | SRS §6.1; see ADR-003 |
| Write lock | `BEGIN IMMEDIATE` | FR-3.2; see ADR-003 |
| Money storage | 64-bit integer minor units | SRS §6.1; see ADR-001, [[monetary-precision]] |
| Auth | Custom `X-User-API-Key` header | SRS §3.2; see ADR-002 |
| Admin auth | `X-Admin-API-Key` from config | SRS §3.2; see ADR-002 |
| Idempotency | User-scoped `Idempotency-Key` header | FR-2.5; see ADR-006 |
| Integrity | SHA-256 hash chain + HMAC-SHA-256 checkpoint | FR-4.3; see ADR-004 |

---

## 3. Application layers

```
┌─────────────────────────────────────────────────────┐
│  Controller layer                                   │
│  Receives HTTP; validates path/query params;        │
│  delegates to services                              │
│  HealthController, UserController, WalletController │
│  TransferController, AdminFundingController,        │
│  AdminLedgerController                              │
└───────────────────────┬─────────────────────────────┘
                        │
┌───────────────────────▼─────────────────────────────┐
│  Service layer                                      │
│  Business rules, auth, ownership, concurrency       │
│  UserService, ApiKeyService, WalletService,         │
│  TransferService, FundingService,                   │
│  AdminLedgerService, LedgerHashChainService,        │
│  RateLimitService                                   │
└───────────────────────┬─────────────────────────────┘
                        │
┌───────────────────────▼─────────────────────────────┐
│  Repository & DB layer                              │
│  Parameterised JDBC; SqliteTransactionExecutor      │
│  (BEGIN IMMEDIATE for writes, BEGIN DEFERRED reads) │
│  UserRepository, WalletRepository,                  │
│  LedgerRepository, TransferRepository,              │
│  IdempotencyRepository                              │
└───────────────────────┬─────────────────────────────┘
                        │
┌───────────────────────▼─────────────────────────────┐
│  SQLite database (WAL mode, FK enforcement)         │
└─────────────────────────────────────────────────────┘
```

**Security & rate-limit filters:** A Spring `SecurityFilterChain` bean
(`SecurityConfig`) intercepts every request. `ApiKeyAuthFilter` passes
`GET /health`, `POST /users`, and the static UI `GET` paths defined in
`SecurityConfig.STATIC_UI_PATHS` (`/`, `/index.html`, `/styles.css`, `/app.js`,
`/favicon.ico`) without credentials, and authenticates all other routes via
`X-User-API-Key` or `X-Admin-API-Key` (never using Spring's auto-configured
`InMemoryUserDetailsManager` or HTTP Basic auth; see ADR-002, NFR-6).
`RateLimitFilter` runs immediately after `ApiKeyAuthFilter` to enforce
in-memory fixed-window rate limits per authenticated `userId` (or per client IP
for unauthenticated/admin routes and failed auth attempts), skipping `GET /health`
and `SecurityConfig.STATIC_UI_PATHS`. This in-memory limiter resets on restart
and is intended for single-instance deployment only.

### 3.1 UML Component Diagram

The component diagram below reflects the actual runtime components under `src/main/`:

```mermaid
flowchart TD
    Client["HTTP Client / Browser UI<br/>(src/main/resources/static: index.html, styles.css, app.js)"]
    subgraph WebSecurity["Security &amp; Cross-Cutting Components"]
        SC["SecurityConfig"]
        AAF["ApiKeyAuthFilter"]
        RLF["RateLimitFilter"]
        RLS["RateLimitService"]
        GEH["GlobalExceptionHandler"]
        SJNC["StrictJsonNumbersConfig"]
    end
    subgraph Controllers["REST Controller Components"]
        HC["HealthController"]
        UC["UserController"]
        WC["WalletController"]
        TC["TransferController"]
        AFC["AdminFundingController"]
        ALC["AdminLedgerController"]
    end
    subgraph Services["Application &amp; Domain Services"]
        US["UserService"]
        AKS["ApiKeyService"]
        WS["WalletService"]
        TS["TransferService"]
        FS["FundingService"]
        ALS["AdminLedgerService"]
        LHCS["LedgerHashChainService"]
        SCUR["SupportedCurrencies"]
    end
    subgraph DataAccess["JDBC Persistence &amp; Database Initialization"]
        STE["SqliteTransactionExecutor"]
        UR["UserRepository"]
        WR["WalletRepository"]
        LR["LedgerRepository"]
        TR["TransferRepository"]
        IR["IdempotencyRepository"]
        DI["DatabaseInitializer"]
        SQLC["SqliteConfig"]
    end
    DB[("SQLite Database (WAL mode)<br/>schema.sql + immutability triggers")]

    Client --> SC
    SC --> AAF --> RLF
    RLF --> RLS
    RLF --> Controllers
    Controllers --> GEH
    Controllers --> SJNC

    UC --> US
    WC --> WS
    TC --> TS
    AFC --> FS
    ALC --> ALS

    US --> AKS
    US --> UR
    US --> STE
    WS --> US
    WS --> WR
    WS --> LR
    WS --> SCUR
    WS --> STE
    TS --> TR
    TS --> IR
    TS --> WR
    TS --> LR
    TS --> LHCS
    TS --> SCUR
    TS --> STE
    FS --> WR
    FS --> LR
    FS --> LHCS
    FS --> SCUR
    FS --> STE
    ALS --> LHCS
    ALS --> STE

    DI --> SQLC
    DI --> LHCS
    DI --> SCUR
    STE --> SQLC
    SQLC --> DB
```

### 3.2 UML Class Diagram

The class diagram below maps the core Java classes, records, and dependencies in `com.finledger.api`:

```mermaid
classDiagram
    class UserController {
        +register(RegisterUserRequest) ResponseEntity
    }
    class WalletController {
        +createWallet(String, CreateWalletRequest, Authentication) ResponseEntity
        +getWalletByUsernameAndCurrency(String, String, Authentication) ResponseEntity
        +getWallet(String, Authentication) ResponseEntity
        +getLedgerHistory(String, Long, Integer, Authentication) ResponseEntity
    }
    class TransferController {
        +createTransfer(String, CreateTransferRequest, Authentication) ResponseEntity
        +getTransfer(String, Authentication) ResponseEntity
        +reverseTransfer(String, Authentication) ResponseEntity
    }
    class AdminFundingController {
        +fundWallet(FundingRequest) ResponseEntity
    }
    class AdminLedgerController {
        +verifyIntegrity() ResponseEntity
        +reconcile() ResponseEntity
    }
    class HealthController {
        +health() ResponseEntity
    }

    class UserService {
        +registerUser(String) RegisteredUser
        +resolveUserIdByUsername(String) String
        +validateUsername(String) void
    }
    class ApiKeyService {
        +generateForUser(String) GeneratedKey
        +parse(String) ParsedKey
        +verify(byte[], byte[], byte[]) boolean
    }
    class WalletService {
        +createWalletByUsername(String, String, String) WalletRecord
        +getWalletByUsernameAndCurrency(String, String, String) WalletRecord
        +getWallet(String, String) WalletRecord
        +getLedgerHistory(String, String, Long, Integer) LedgerHistoryResponse
    }
    class TransferService {
        +createTransfer(String, String, String, String, String, Long) TransferExecutionResult
        +getTransfer(String, String) TransferRecord
        +reverseTransfer(String, String) TransferRecord
        +computeFingerprint(String, String, String, String, long) byte[]
    }
    class FundingService {
        +fundWallet(String, Long, String) FundingResult
    }
    class AdminLedgerService {
        +verifyIntegrity() LedgerIntegrityReport
        +reconcile() ReconciliationReport
    }
    class LedgerHashChainService {
        +GENESIS_HASH : byte[]
        +canonicalEncode(...) byte[]
        +computeEntryHash(byte[], byte[]) byte[]
        +computeCheckpointMac(long, byte[]) byte[]
    }
    class SqliteTransactionExecutor {
        +executeWrite(SqlWork) T
        +executeRead(SqlWork) T
        +executeReadTransaction(SqlWork) T
    }

    class UserRepository {
        +insert(Connection, UserRecord) void
        +findById(Connection, String) UserRecord
        +findByUsernameIgnoreCase(Connection, String) UserRecord
        +existsByUsernameIgnoreCase(Connection, String) boolean
    }
    class WalletRepository {
        +insert(Connection, WalletRecord) void
        +findById(Connection, String) WalletRecord
        +findByUserAndCurrency(Connection, String, String) WalletRecord
        +addBalance(Connection, String, long) void
    }
    class LedgerRepository {
        +createWalletAccount(Connection, String, String, String) void
        +insertTransaction(Connection, String, String, String, String, String) void
        +appendBalancedEntriesAndUpdateCheckpoint(...) void
        +findWalletEntriesAfterSequence(Connection, String, long, int) List
        +validateBalanced(String, List) void
    }
    class TransferRepository {
        +insert(Connection, TransferRecord) void
        +findById(Connection, String) TransferRecord
        +markReversed(Connection, String) void
    }
    class IdempotencyRepository {
        +findByUserAndKey(Connection, String, String) IdempotencyRecord
        +insert(Connection, IdempotencyRecord) void
    }

    class UserRecord {
        +userId : String
        +username : String
        +apiKeyHash : byte[]
        +apiKeySalt : byte[]
    }
    class WalletRecord {
        +walletId : String
        +userId : String
        +currencyCode : String
        +balanceMinor : long
    }
    class TransferRecord {
        +transferId : String
        +sourceWalletId : String
        +destinationWalletId : String
        +currencyCode : String
        +amountMinor : long
        +status : String
        +reversalOf : String
        +createdAt : String
    }
    class IdempotencyRecord {
        +userId : String
        +idempotencyKey : String
        +requestFingerprint : byte[]
        +transferId : String
        +createdAt : String
    }
    class LedgerEntryDraft {
        +entryId : String
        +accountId : String
        +currencyCode : String
        +debitMinor : long
        +creditMinor : long
    }

    UserController --> UserService
    WalletController --> WalletService
    TransferController --> TransferService
    AdminFundingController --> FundingService
    AdminLedgerController --> AdminLedgerService

    UserService --> ApiKeyService
    UserService --> UserRepository
    UserService --> SqliteTransactionExecutor
    WalletService --> UserService
    WalletService --> WalletRepository
    WalletService --> LedgerRepository
    WalletService --> SqliteTransactionExecutor
    TransferService --> TransferRepository
    TransferService --> IdempotencyRepository
    TransferService --> WalletRepository
    TransferService --> LedgerRepository
    TransferService --> LedgerHashChainService
    TransferService --> SqliteTransactionExecutor
    FundingService --> WalletRepository
    FundingService --> LedgerRepository
    FundingService --> LedgerHashChainService
    FundingService --> SqliteTransactionExecutor
    AdminLedgerService --> LedgerHashChainService
    AdminLedgerService --> SqliteTransactionExecutor

    UserRepository ..> UserRecord
    WalletRepository ..> WalletRecord
    TransferRepository ..> TransferRecord
    IdempotencyRepository ..> IdempotencyRecord
    LedgerRepository ..> LedgerEntryDraft
```

---

## 4. API endpoints

| Method | Path | Auth required | SRS ref |
|---|---|---|---|
| GET | `/health` | None | SRS §3.3 |
| POST | `/users` | None | FR-1.1 |
| POST | `/users/{username}/wallets` | X-User-API-Key | FR-1.2 |
| GET | `/users/{username}/wallets/{currencyCode}` | X-User-API-Key | FR-1.3 |
| GET | `/wallets/{walletId}` | X-User-API-Key | FR-1.3 |
| GET | `/wallets/{walletId}/ledger-entries` | X-User-API-Key | FR-4.7 |
| POST | `/admin/funding` | X-Admin-API-Key | FR-1.4 |
| POST | `/transfers` | X-User-API-Key | FR-2.1 |
| GET | `/transfers/{transferId}` | X-User-API-Key | FR-2.1 |
| POST | `/transfers/{transferId}/reversal` | X-User-API-Key | FR-4.5 |
| GET | `/admin/reconciliation` | X-Admin-API-Key | FR-5 |
| GET | `/admin/ledger-integrity` | X-Admin-API-Key | FR-4.3 |

The `GET /health` endpoint returns `{"status":"UP"}` with `200 OK` and requires
no authentication. It is public by SRS §3.3.

---

## 5. Entity-Relationship diagram

```mermaid
erDiagram
    users {
        TEXT user_id PK
        TEXT username UK
        BLOB api_key_hash
        BLOB api_key_salt
    }
    wallets {
        TEXT wallet_id PK
        TEXT user_id FK
        TEXT currency_code
        INTEGER stored_balance_minor
    }
    ledger_accounts {
        TEXT account_id PK
        TEXT account_type
        TEXT wallet_id FK
        TEXT currency_code
    }
    ledger_transactions {
        TEXT ledger_transaction_id PK
        TEXT type
        TEXT reference_id
        TEXT currency_code
        TEXT created_at
    }
    ledger_entries {
        TEXT entry_id PK
        INTEGER sequence_no
        TEXT transaction_id FK
        TEXT account_id FK
        TEXT currency_code
        INTEGER debit_minor
        INTEGER credit_minor
        BLOB previous_hash
        BLOB entry_hash
        TEXT created_at
    }
    transfers {
        TEXT transfer_id PK
        TEXT source_wallet_id FK
        TEXT destination_wallet_id FK
        TEXT currency_code
        INTEGER amount_minor
        TEXT status
        TEXT reversal_of_transfer_id FK
        TEXT created_at
    }
    idempotency_records {
        TEXT user_id FK
        TEXT idempotency_key
        BLOB request_fingerprint
        TEXT transfer_id FK
        TEXT created_at
    }
    integrity_checkpoints {
        INTEGER checkpoint_id PK
        BLOB chain_head_hash
        INTEGER last_entry_sequence
        BLOB checkpoint_mac
        TEXT updated_at
    }

    users ||--o{ wallets : "owns"
    wallets ||--|| ledger_accounts : "has one"
    wallets ||--o{ transfers : "source"
    wallets ||--o{ transfers : "destination"
    users ||--o{ idempotency_records : "has"
    transfers ||--o| idempotency_records : "recorded by"
    transfers ||--o| transfers : "reversal-of"
    ledger_transactions ||--o{ ledger_entries : "groups"
    ledger_accounts ||--o{ ledger_entries : "history"
```

> **Notes on the ER diagram:**
> - The `users` table uses 4 columns (`user_id`, `username`, `api_key_hash`,
>   `api_key_salt`), plus a case-insensitive unique index `uq_users_username_lower`
>   on `LOWER(username)`. `username` is the human-readable identifier used for
>   registration and username-based wallet routes, while `user_id` (UUID) remains
>   the internal primary key and the public lookup identifier embedded in `X-User-API-Key`.
>   See ADR-002 for the resolution of the conflicting `api_key_id` column proposed
>   in `database-ledger-design.md`.
> - The `ledger_accounts.wallet_id` is `NULL` for the system funding account
>   (`account_type = 'SYSTEM_FUNDING'`).
> - `integrity_checkpoints` has at most one row (`checkpoint_id = 1`).

---

## 6. Sequence diagrams

### 6.1 User registration

```
Client                  UserController         UserService          UserRepository
  │                           │                     │                     │
  │── POST /users ────────────▶                     │                     │
  │                           │── register() ───────▶                     │
  │                           │                     │── generateUserId()  │
  │                           │                     │── generateApiKey()  │
  │                           │                     │── hashKey(salt)     │
  │                           │                     │── insert(user) ─────▶
  │                           │                     │◀── OK ──────────────│
  │◀── 201 {userId, username, apiKey} ──│◀── RegisteredUser ──│           │
```

The plain API key is returned once and never stored.

---

### 6.2 Wallet creation

```
Client       ApiKeyAuthFilter   WalletController    WalletService          DB
  │                 │                  │                  │                 │
  │─ POST /users/{username}/wallets ──▶│                  │                 │
  │  X-User-API-Key │─ parse/verify ──▶│                  │                 │
  │                 │                  │── createWallet() ────────────────▶ │
  │                 │                  │                  │── resolve username
  │                 │                  │                  │   & check owner == authUser
  │                 │                  │                  │   & check currency
  │                 │                  │                  │── BEGIN IMMEDIATE ──▶
  │                 │                  │                  │── check duplicate & INSERT wallet
  │                 │                  │                  │── INSERT ledger_account ──▶
  │                 │                  │                  │── COMMIT ───────────▶
  │◀─ 201 WalletRecord ────────────────│◀─────────────────│                 │
```

---

### 6.3 Admin funding (double-entry)

```
Client       AdminFundingController    FundingService         DB
  │                    │                     │                 │
  │─ POST /admin/funding ─▶                  │                 │
  │  X-Admin-API-Key   │── fundWallet() ────▶                 │
  │                    │                     │── BEGIN IMMEDIATE ──▶
  │                    │                     │── SELECT wallet & accounts
  │                    │                     │── INSERT LedgerTransaction
  │                    │                     │── INSERT LedgerEntry (debit system)
  │                    │                     │── INSERT LedgerEntry (credit wallet)
  │                    │                     │── UPDATE wallet stored_balance
  │                    │                     │── UPDATE integrity_checkpoints
  │                    │                     │── COMMIT ───────────▶
  │◀─ 200 {walletId, balanceMinor, currencyCode} ──│           │
```

---

### 6.4 Transfer with idempotency

```
Client     ApiKeyAuthFilter   TransferController    TransferService         DB
  │               │                  │                     │                 │
  │─ POST /transfers ───────────────▶│                     │                 │
  │  X-User-API-Key                  │── createTransfer() ▶│                 │
  │  Idempotency-Key                 │                     │── pre-lock read: ownership & currency
  │               │                  │                     │── BEGIN IMMEDIATE ▶
  │               │                  │                     │── SELECT idempotency record
  │               │                  │                       if exists & same fingerprint:
  │               │                  │                     │── COMMIT; return 200 replay
  │               │                  │                       if exists & different fingerprint:
  │               │                  │                     │── ROLLBACK; return 409 conflict
  │               │                  │                       if new:
  │               │                  │                     │── check source balance ≥ amount
  │               │                  │                     │── INSERT Transfer
  │               │                  │                     │── INSERT LedgerTransaction
  │               │                  │                     │── INSERT LedgerEntry (debit source)
  │               │                  │                     │── INSERT LedgerEntry (credit dest)
  │               │                  │                     │── UPDATE both wallet balances
  │               │                  │                     │── INSERT IdempotencyRecord
  │               │                  │                     │── UPDATE integrity_checkpoints
  │               │                  │                     │── COMMIT ────────▶
  │◀─ 201 TransferRecord ────────────│◀────────────────────│                 │
```

If `BEGIN IMMEDIATE` returns `SQLITE_BUSY`, the service retries up to the
configured limit and then returns `503 Service Unavailable` with a
`Retry-After` header. See ADR-003 and `docs/design/transfer-and-concurrency-design.md`.

---

### 6.5 Concurrent transfer safety

```
Request A (BEGIN IMMEDIATE) ────────────── holds write lock
Request B (BEGIN IMMEDIATE) ──────────────────── SQLITE_BUSY → retry → ...
                                                  (blocked until A commits)
Request A (check balance, debit, credit, COMMIT)
Request B (BEGIN IMMEDIATE succeeds) ─────────────────────────────────────
Request B (checks updated balance; may fail with insufficient funds)
```

SQLite serialises writers. The write lock is taken before the balance check
to prevent lost updates. See [[race-conditions]] and ADR-003.

---

### 6.6 Reversal

```
Client     ApiKeyAuthFilter   TransferController    TransferService         DB
  │               │                  │                     │                 │
  │─ POST /transfers/{id}/reversal ─▶│                     │                 │
  │  X-User-API-Key                  │── reverseTransfer()▶│                 │
  │               │                  │                     │── BEGIN IMMEDIATE ▶
  │               │                  │                     │── SELECT original Transfer
  │               │                  │                     │── verify: caller owns source wallet
  │               │                  │                     │── verify: status == COMPLETED
  │               │                  │                     │── verify: not already reversed
  │               │                  │                     │── verify: not itself a reversal
  │               │                  │                     │── verify: dest has enough funds
  │               │                  │                     │── INSERT reversal Transfer
  │               │                  │                     │── INSERT LedgerTransaction
  │               │                  │                     │── INSERT LedgerEntry (debit dest←source)
  │               │                  │                     │── INSERT LedgerEntry (credit source)
  │               │                  │                     │── UPDATE both wallet balances
  │               │                  │                     │── UPDATE original transfer status → REVERSED
  │               │                  │                     │── UPDATE integrity_checkpoints
  │               │                  │                     │── COMMIT ────────▶
  │◀─ 201 TransferRecord ────────────│◀────────────────────│                 │
```

---

## 7. Security model

| Concern | Mechanism |
|---|---|
| User identity | `X-User-API-Key` header; server verifies salted hash (ADR-002) |
| Admin identity | `X-Admin-API-Key` read from environment variable; not stored in DB |
| Ownership | Service layer: `authenticatedUserId == wallet.user_id` |
| Input validation | Bean Validation + parameterised SQL |
| Secret exposure | API key never logged; not in error responses; not committed |
| Ledger tampering | SHA-256 hash chain + HMAC-SHA-256 checkpoint (ADR-004) |
| Concurrency | `BEGIN IMMEDIATE` serialises writers (ADR-003) |
| Rate limiting | `RateLimitFilter` + `RateLimitService` (in-memory fixed window; single-instance only) |

---

## 8. References

- SRS v1.3: `brain/srs/Financial_Ledger_Digital_Wallet_SRS_v1.3.pdf`
- Design documents: `docs/design/`
- ADRs: `docs/adr/`
- Research notes: `brain/resources/`
  - [[double-entry-accounting]]
  - [[sqlite-acid-transactions-final]]
  - [[sqlite-wal-mode]]
  - [[race-conditions]]
  - [[spring-transactional]]
  - [[api-idempotency-keys]]
  - [[api-key-authentication]]
  - [[immutable-audit-trails-and-reversals]]
  - [[ledger-reconciliation]]
  - [[monetary-precision]]
  - [[integration-testing-and-rollback]]
