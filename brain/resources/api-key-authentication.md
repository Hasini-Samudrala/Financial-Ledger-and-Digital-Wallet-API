---
date: 2026-11-28
tags:
  - financial-ledger
  - security
  - api-keys
  - authentication
  - hashing
source:
  - "https://cheatsheetseries.owasp.org/cheatsheets/REST_Security_Cheat_Sheet.html (OWASP REST Security Cheat Sheet)"
  - "https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/security/MessageDigest.html (Oracle Java SE 21 MessageDigest)"
  - "https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/security/SecureRandom.html (Oracle Java SE 21 SecureRandom)"
---

# API Key Authentication, Secret Storage, and Constant-Time Verification

## Summary

API keys authenticate service or client requests without interactive logins, but treating them casually—such as storing raw secrets in a database, sending them in URLs, or comparing hashes with early-exit equality—creates serious security risks. Authoritative guidance from OWASP and Java SE 21 security APIs recommends generating high-entropy random secrets with a cryptographically strong generator, storing only cryptographic hashes at rest, transmitting keys in HTTP headers over TLS, and verifying digests in constant time.

*Labels used below: **Research sources** reflects OWASP REST Security Cheat Sheet and Oracle Java SE 21 documentation. **Ours** indicates our project-specific implementation choices.*

## Key Takeaways

- **Never store raw API secrets in the database (Research sources):** Plaintext secrets stored at rest can be harvested immediately if the database or a backup leaks. Server-generated, high-entropy keys should be displayed once upon issuance and persisted only as a cryptographic hash (such as SHA-256).
- **Generate secrets with a CSPRNG (Research sources):** Predictable generators such as `java.util.Random` are unsafe for security tokens; `java.security.SecureRandom` provides cryptographically strong random bytes suitable for unpredictable tokens and salts.
- **Separate public lookup identifiers from secrets (Ours + Research alignment):** Because salted hashes cannot be queried directly by hash value alone, embedding a non-secret public identifier (such as `userId` in `flw_<userId>.<secret>`) lets the server perform an O(1) primary-key lookup to load the user's salt and stored hash before verifying the secret.
- **Verify hashes in constant time (Research sources):** Standard byte-array or string equality exits at the first mismatched byte, creating a timing side-channel. `MessageDigest.isEqual(byte[], byte[])` in Java SE 21 compares fixed-length digests in time independent of byte contents.
- **Protect keys in transport and error responses (Research sources):** API keys must be sent in HTTP headers (never in URL query strings, which leak into logs), return `401 Unauthorized` for missing/invalid keys and `403 Forbidden` when an authenticated caller lacks permission, and be backed by rate limiting (`429 Too Many Requests`) against brute-force attempts.

## Relevance to Financial Ledger

- **FR-1.1 & NFR-6 (Credential Issuance & Storage):** `UserService` and `ApiKeyService` generate 256-bit random secrets and 256-bit random salts via `SecureRandom`, format keys as `flw_<userId>.<hexSecret>`, return the raw key once at `POST /users`, and persist only `SHA-256(salt || secret)` and `salt` in `users`.
- **NFR-5 & NFR-7 (Error Handling & Access Control):** `ApiKeyAuthFilter` extracts `userId` for lookup, verifies the salted hash using `MessageDigest.isEqual`, returns `401 INVALID_API_KEY` without revealing whether the user exists, and leaves resource ownership checks (`403 FORBIDDEN`) to the service layer.
- **Rate Limiting:** `ApiKeyAuthFilter` and `RateLimitFilter` enforce IP-based throttling on repeated failed authentication attempts and registration, returning `429 RATE_LIMIT_EXCEEDED` with `Retry-After`.

## Additional Interpretation

*Ours, not directly specified in the cited OWASP summary:*
- **Why salted SHA-256 instead of bcrypt/Argon2:** Slow password KDFs defend low-entropy human passwords against offline brute-forcing. Because our API secrets are already 256-bit random tokens, a unique 256-bit salt plus SHA-256 prevents rainbow tables while keeping per-request API authentication fast.

## Source Limitations

- The OWASP REST Security Cheat Sheet gives general REST API guidance (emphasizing HTTPS and rate limiting) and does not prescribe our specific `flw_<userId>.<secret>` token format or three-column SQLite schema.
- TLS/HTTPS termination is out of scope for the local demonstration server and must be provided by a reverse proxy in any non-local deployment.

## Related Notes

- [[api-idempotency-keys]]
- [[integration-testing-and-rollback]]
