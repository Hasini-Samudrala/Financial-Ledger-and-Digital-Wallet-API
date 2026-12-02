---
name: local-check
description: Runs a consistent local build, test, and health-check verification of the Financial Ledger and Digital Wallet API before a pull request is submitted.
---

# Local Check

## Purpose

Run a consistent local verification of the Financial Ledger & Digital Wallet API before changes are submitted through a pull request.

## Prerequisites & Verification Commands

- **Java:** JDK 21+ (`java -version`).
- **Repository validation:** `python .github/scripts/ci_checks.py` (or `python3 .github/scripts/ci_checks.py`).
- **Automated tests (isolated test database via `src/test/resources/application.properties`):**
  - Windows: `.\mvnw.cmd test`
  - Linux/macOS: `./mvnw test`
- **Package build:** `.\mvnw.cmd package -DskipTests` (or `./mvnw package -DskipTests`).
- **Disposable-DB startup & health probe:** Set `ADMIN_API_KEY` and Base64 `LEDGER_HMAC_SECRET` (>= 32 bytes), start with `--spring.datasource.url=jdbc:sqlite:./target/local-check/check.db` (never `./data/financial_ledger.db`), verify `GET /health` returns `200 {"status":"UP"}`, then stop the server.

## Instructions

When asked to run a local check:

1. Inspect the project structure and identify the build tool (`mvnw` / `mvnw.cmd`) and available test commands.

2. Check that Java 21 is installed.

3. Run the CI validation script, Maven build, and automated tests against the isolated test configuration.

4. Report any compilation errors or test failures clearly.

5. Start the Spring Boot application against a disposable SQLite database (with local test `ADMIN_API_KEY` and `LEDGER_HMAC_SECRET` environment variables).

6. Check the application's read-only health endpoint at `GET /health` as specified in SRS §3.3 (`{"status":"UP"}`).

7. Confirm whether the application starts and responds successfully, then stop the disposable server cleanly.

8. Do not modify source code just to make a check pass without explaining the change.

9. Never perform destructive operations or send real financial transactions during verification.

10. Never expose API keys, passwords, or other secrets in logs or reports.


## Important Project Checks

As the project develops, verify:

- Database connection and SQLite initialisation (`DatabaseInitializer`, WAL mode, `PRAGMA foreign_keys = ON`, `synchronous = FULL`, `busy_timeout = 5000`).

- Application startup.

- Health endpoint availability (`GET /health`).

- Automated unit and integration tests (`43` JUnit tests under `src/test/java`).

- Transaction rollback behaviour where tests are available.

- No unintended changes to the database or existing data.


## Research References

Use these notes when relevant:

- [[integration-testing-and-rollback]]

- [[sqlite-acid-transactions-final]]

- [[spring-transactional]]


## Output Format

After running the checks, provide:

- **Build:** Pass or Fail.

- **Tests:** Pass or Fail, including the exact number of tests executed.

- **Application startup:** Pass, Fail, or Not Checked.

- **Health endpoint:** Pass, Fail, or Not Implemented.

- **Issues:** Errors or warnings found.

- **Next steps:** What needs to be fixed.


## Safety Rules

- Do not delete project files or production/demo databases.

- Do not use production credentials.

- Do not perform real wallet transfers.

- Do not claim a check passed unless it was actually executed.

- Ask before making significant changes to project configuration.


## Quality Check

Before finishing, make sure every reported result is based on an actual command or test execution.
