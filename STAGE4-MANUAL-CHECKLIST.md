# Stage 4 — Manual Checklist (Review and Release)

Nothing below has been performed by the repository tooling. Tick an item only after you have done it, and record evidence (command output, screenshot, PR/run link) under `brain/projects/skill-evaluations.md` or `brain/projects/stage-reviews.md`. Do not paste API keys or secrets.

## 0. Before anything else (local build)
- [ ] `./mvnw clean test` — expect **43 tests, 0 failures, 0 errors** (41 previously recorded + 2 added in the final audit pass). If a count differs, update `CHANGELOG.md`, `docs/traceability-matrix.md`, `brain/projects/stage-reviews.md`, `brain/projects/skill-evaluations.md`.
- [ ] `./mvnw -B -X clean compile | grep -F -e "-Xlint:unchecked"` prints the compiler options (proves lint is on).
- [ ] `./mvnw clean package -DskipTests` succeeds.
- [ ] `python3 .github/scripts/ci_checks.py` prints PASSED.
- [ ] If `decimalMonetaryAmountsAreRejectedWithoutAnyStateChange` fails, a decimal amount is being accepted: stop and fix before the demo. If the build fails to compile `StrictJsonNumbersConfig`, replace it with `spring.jackson.deserialization.accept-float-as-int=false` in both `application.properties` files (see `DEF-15`).

## 1. Team / GitHub (cannot be done by tooling)
- [ ] Create a feature branch, commit in meaningful increments, open a PR, get at least one human review (SDLC §4/§6). Every member's contribution must be visible in commit history (SB-6).
- [ ] Confirm the GitHub Actions run passes on the PR and on push; record the run link.
- [ ] Link GitHub Issues in `docs/traceability-matrix.md` if issues were used (currently `Pending`).
- [ ] Regenerate the SRS PDF from the team's source with `docs/srs-change-record.md` (CR-1..CR-3) folded in.

## 2. Live demonstration on a disposable database
The demo must NOT use the default `./data/financial_ledger.db`. `SPRING_DATASOURCE_URL` overrides it with a separate file under `target/` (git-ignored; the folder is created automatically). Delete `target/stage4-demo/` to reset.

**Windows PowerShell** (Windows PowerShell 5.1 or PowerShell 7):
```powershell
function New-RandomBase64([int]$Bytes) {
    $buf = New-Object byte[] $Bytes
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    $rng.GetBytes($buf); $rng.Dispose()
    [Convert]::ToBase64String($buf)
}
$env:SPRING_DATASOURCE_URL = "jdbc:sqlite:./target/stage4-demo/demo_ledger.db"
$env:ADMIN_API_KEY         = New-RandomBase64 24     # demo-only, never reuse or commit
$env:LEDGER_HMAC_SECRET    = New-RandomBase64 32     # 32 random bytes from the OS CSPRNG
.\mvnw.cmd spring-boot:run
# second terminal:
curl.exe http://localhost:8080/health                # -> {"status":"UP"}
```

**macOS / Linux / Git Bash:**
```bash
export SPRING_DATASOURCE_URL=jdbc:sqlite:./target/stage4-demo/demo_ledger.db
export ADMIN_API_KEY=$(openssl rand -base64 24)
export LEDGER_HMAC_SECRET=$(openssl rand -base64 32)
./mvnw spring-boot:run
curl http://localhost:8080/health                    # -> {"status":"UP"}
```
- [ ] Confirm the demo used the separate file: `target/stage4-demo/demo_ledger.db` exists and `data/financial_ledger.db` (if you have one) has an unchanged modified time.
- [ ] Demonstrate FR-1 .. FR-5 with Postman/curl (register, wallet, fund, transfer, replay, concurrent transfers, reversal, ledger history, integrity, reconciliation). Request examples are in `README.md`.
- [ ] Run **simulate-transfer** end to end (14 steps, `brain/skills/simulate-transfer/SKILL.md`); record output in `brain/projects/skill-evaluations.md`.
- [ ] Run **local-check** live (`brain/skills/local-check/SKILL.md`); record output.
- [ ] Run **brain-query** live with a question answered from cited notes; record output.
- [ ] Walk one requirement from Brain note → ADR → code → test using `docs/traceability-matrix.md` (suggested: FR-2.5 idempotency: `[[api-idempotency-keys]]` → ADR-006 → `TransferService` → `TransferAndConcurrencyIntegrationTest`).

## 3. Release
- [ ] After all of the above pass: move `CHANGELOG.md` "Unreleased" to a version, create the release tag, and record it in `brain/log.md`.
