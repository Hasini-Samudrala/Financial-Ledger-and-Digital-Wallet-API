# SRS Change Record (clarifications to SRS v1.3)

- **Baseline:** `brain/srs/Financial_Ledger_Digital_Wallet_SRS_v1.3.pdf` (unchanged in this repository).
- **Date:** 2026-11-28
- **Status:** Documented clarifications of accepted design decisions and implemented behaviour. The PDF must be regenerated from the team's SRS source (not present in the repository) to fold these in; until then this record is the authoritative amendment to the sections listed below.

| ID | SRS sections affected | Summary |
|---|---|---|
| CR-1 | FR-1.1, FR-1.2, FR-1.5, §3.3, App. B (User) | Wallet routes use a username that maps to an internal UUID |
| CR-2 | §3.4, NFR-5 | HTTP 429 `RATE_LIMIT_EXCEEDED` with `Retry-After` |
| CR-3 | FR-5.1, FR-5.2, §6.1, FR-2.8, NFR-3 | Exact aggregate totals; transaction amount cap and balance-overflow rejection |

## CR-1 — Username-based wallet routes (accepted in ADR-002 and ADR-006)

Registration takes a unique, case-insensitive username (3–20 characters, `[A-Za-z0-9_]`). The system generates the permanent `userId` UUID, which is never exposed as a route key for wallet creation and remains the only identifier used for ownership, ledger and idempotency relationships. The API key format `flw_<userId>.<secret>` is unchanged. Wallet IDs, transfer IDs, ledger and transaction IDs remain UUIDs.

Replacement text:

- **§3.3 endpoints:** `POST /users` (register with `username`; returns `userId`, `username` and the API key once); `POST /users/{username}/wallets` (create wallet, user key); `GET /users/{username}/wallets/{currencyCode}` (owner); `GET /wallets/{walletId}` (owner, UUID). All other rows are unchanged.
- **FR-1.1:** The system shall create a user from a unique username, generate an immutable UUID `userId`, and return `userId`, `username` and an API key shown only once. A taken username returns HTTP 409 `DUPLICATE_USERNAME`; an invalid username returns HTTP 400.
- **FR-1.2:** An authenticated user shall create a wallet for a supported currency, one per currency (duplicate → HTTP 409). The `userId` that the path `{username}` resolves to shall equal the authenticated user's ID, otherwise HTTP 403; an unknown username returns HTTP 404 `USER_NOT_FOUND`.
- **FR-1.5:** All internal identifiers are UUIDs. Path parameters that carry a UUID (`walletId`, `transferId`) are validated before any database access (HTTP 400 on malformed input). A username is a lookup alias validated against its pattern, not a UUID.
- **App. B User entity:** adds `username` (case-insensitive unique index `uq_users_username_lower`).

Verification: `ApiMilestoneIntegrationTest` (registration, username wallet creation/lookup, ownership, validation); `docs/openapi.yaml` paths `/users/{username}/wallets` and `/users/{username}/wallets/{currencyCode}`.

## CR-2 — Rate limiting and HTTP 429

The service applies a single-instance, in-memory fixed-window rate limiter (`app.rate-limit.*`; default window 60 s): public/IP requests (including `POST /users`), admin requests, per-user transfer requests, per-user general requests, and a failed-authentication throttle per client IP. Exceeding a limit returns HTTP 429 with `Retry-After` (seconds) and the standard error envelope code `RATE_LIMIT_EXCEEDED`; `GET /health` is exempt. Counters reset on restart and are not shared across instances.

Replacement text:

- **§3.4 status codes:** add `429 rate limit exceeded (Retry-After)`.
- **NFR-5:** add "Request rates and repeated failed authentication attempts are throttled."

Verification: `RateLimitIntegrationTest`; `docs/openapi.yaml` (`TooManyRequests` response, `RATE_LIMIT_EXCEEDED`); ADR-006 error catalogue.

## CR-3 — Exact aggregate totals and amount bounds

- **FR-2.8 / NFR-3 / §6.1:** Amounts are positive 64-bit integer minor units not exceeding `app.max-transaction-amount-minor` (default 100000000000). Funding, transfers and reversals that would push a wallet balance beyond the signed 64-bit range are rejected with HTTP 400 `INVALID_AMOUNT` and change nothing. A non-integer JSON amount (for example `10.5`) is rejected with HTTP 400 `VALIDATION_ERROR` and is never rounded.
- **FR-5.1 / FR-5.2:** Per-currency debit/credit totals, per-transaction totals and ledger-derived wallet balances are computed exactly by accumulating individual ledger rows as Java `BigInteger` (no floating point, no SQLite `SUM()`). The values in the reconciliation report are JSON integers and may exceed 2^63−1; clients must parse them as big integers. No aggregate limit is imposed by the algorithm; the practical bound is the time and memory of a full ledger scan.

Verification: `MaxAmountValidationIntegrationTest`; `AuditRegressionIntegrationTest` (overflow rollback tests, `reconciliationReportsExactTotalsBeyondInt64AndModifiesNothing`, `decimalMonetaryAmountsAreRejectedWithoutAnyStateChange`).
