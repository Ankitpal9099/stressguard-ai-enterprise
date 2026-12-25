# Testing (Phase 3)

Everything on this page comes from real runs on the development PC (Windows 11, JDK 21, Docker Desktop, PostgreSQL 16 in a container). Nothing is estimated. At the end there is a list of what was **not** tested.

## 1. Result

```
mvn verify  (backend)
Tests run: 134, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS      Total time: 40.8 s
```

This result was reached twice: once after the fixes of section 2 (40.8 s) and once more at the very end, after the mutation check and the restoring of every changed file (51.6 s, again 134 tests and 0 failures). The run time varies with the PC; these are two measurements, not a promise.

| Test class | Tests | Needs database | What it proves |
|---|---:|:-:|---|
| `ArchitectureTest` | 9 | no | module boundaries, no cycles, controllers never touch repositories or return entities |
| `SharedUnitTest` | 8 | no | random tokens, SHA-256 against a known test vector, e-mail normalising, the tenant context (restored after use, after an error, never leaks into another thread) |
| `ConfigDefaultsTest` | 2 | no | safe defaults apply when only the secret is given; the JWT secret itself has no default |
| `PasswordServiceTest` | 4 | no | Argon2id hash with the OWASP minimum cost and random salt, right/wrong password, password policy, decoy check |
| `FixedWindowRateLimiterTest` | 3 | no | rate-limit window logic with a fake clock |
| `RoleRulesTest` | 4 | no | who may assign which role |
| `SlugTest` | 4 | no | organisation slug generation |
| `DatabaseSecurityTest` | 18 | yes | row-level security, grants, composite keys and audit triggers, **straight against PostgreSQL as the real application role** |
| `TenantIsolationTest` | 11 | yes | two companies try every endpoint on each other: no leak, no difference between "other company's id" and "id that does not exist" |
| `RbacTest` | 9 | yes | 6 roles x 26 endpoints; no token = 401; suspension and role change act immediately |
| `AuthFlowTest` | 22 | yes | register, login, lockout, refresh rotation, theft detection, change password, headers |
| `TokenAttackTest` | 12 | yes | forged, expired, altered, `alg: none`, wrong algorithm, wrong issuer tokens |
| `StructureAndPeopleTest` | 14 | yes | branches, departments, invitations, role rules, last admin |
| `AuditTest` | 7 | yes | important actions are recorded with who did what; no password or token inside; failed logins do not reveal whether an e-mail exists; a failure that rolls back a request still leaves its trace; denied requests are audited; filtering and paging; no API changes or deletes audit rows |
| `RateLimitIntegrationTest` | 2 | yes | the sixth sign-in request within a minute gets 429 with `Retry-After` (limit set to 5 in this test); the limit covers only the auth endpoints |
| `PlatformAndDocsTest` | 5 | yes | the bootstrap Super Admin exists once with a hashed password and no other default account exists; health shows no details; no other actuator endpoint; OpenAPI document with bearer auth; CORS closed unless an origin is listed |
| **Total** | **134** | | 34 without a database, 100 with |

How the tests run: a single PostgreSQL 16 container is started by Testcontainers for the whole test run. Flyway applies the three real migrations as an owner role. The application connects as `stressguard_app`, the same kind of restricted role used in production (not a superuser, no table ownership, no row-level-security bypass). The test passwords exist only inside that throw-away container.

## 2. The first run found problems (honest history)

The **first** full run of the new tests was not green: **134 tests, 4 failures**. Each failure was analysed before anything was changed:

| # | Failing test | Cause | Fixed in |
|---|---|---|---|
| 1 | `AuthFlowTest` - reusing an old refresh token | **A real defect in the code.** One theft incident wrote two `REFRESH_REUSE_DETECTED` alarms: the real owner's next attempt hit a token that the first alarm had already revoked and raised the alarm again | the code (`AuthTx.rotate`): only a token that was *used* raises the alarm; a token that is merely *revoked* is refused quietly |
| 2 | `AuthFlowTest` - access token used as refresh token | the test expected 401 but the endpoint answers 400 for an over-long value (size check) | the test: 400 or 401 are both a correct refusal |
| 3 | `TenantIsolationTest` - search `q=_` | the test expected no hits for the character `_`, but demo people are legitimately named like `HR_MANAGER Person` | the test: search for `BRANCH_MANAGE_` with a control value |
| 4 | `TenantIsolationTest` - audit list "contains another company's id" | the id sat inside the `details.path` of an `ACCESS_DENIED` event: the company's own person had typed the other company's id into a forbidden request, and the audit log echoes the path | the test: it now proves the id appears **only** there, that every row belongs to the right organisation, and that the actor belongs to it |

The second full run: **134 tests, 0 failures** (the result above). Failure 4 also produced an entry in the known-limits list: the audit log echoes requested paths (`SECURITY.md`, point 17).

## 3. Mutation check: can the tests actually fail?

A green result only means something if the tests would be red when the protection is missing. So the protections were **broken on purpose, one at a time**, and the matching tests were run. A script applied each change, ran the tests, and restored the original file automatically (checked afterwards byte by byte).

| # | What was broken | Tests run | Result |
|---|---|---|---|
| 1 | Row-level security of `branches` and `departments` opened to everybody (`USING (true)`) | `DatabaseSecurityTest`, `TenantIsolationTest` (29) | **6 failures, all in `DatabaseSecurityTest`** ("no context sees nothing", "own rows only", "cannot change or delete another organisation's rows", ...). `TenantIsolationTest` stayed green because the service filter was still active |
| 2 | The service-level `org_id` filter removed from branches (row-level security intact) | `TenantIsolationTest` (11) | **11 passed.** Expected: the database layer alone still blocks every leak |
| 3 | Both removed together (open policy **and** no service filter) | `TenantIsolationTest` (11) | **6 failures**, for example `GET /api/v1/branches/{id}` with another organisation's id returned that branch (a real leak that the test caught) |
| 4 | `BRANCH_MANAGE` check on the branch controller weakened to `BRANCH_READ` | `RbacTest` (9) | **1 failure**: a BRANCH_MANAGER got `201` on `POST /branches` instead of `403` |
| 5 | "Token issued before the last password change is invalid" check skipped | `AuthFlowTest` (22) | **1 failure**: the old access token was still accepted after a password change |

Meaning: each layer is checked by tests that really fail without it, and results 1 to 3 show the two isolation layers are independent - each one alone stops the leak, only both together removing it let data through.

Limits of this check: five hand-picked changes, not a systematic mutation-testing tool (such as PIT); only `branches`/`departments` were opened in 1 to 3 (other tables are covered by the direct database tests, which were not mutated). After the check, all four changed files were restored and the full suite was run again (see the final result at the top).

## 4. Real-configuration smoke test

The 134 tests use test settings. A separate manual check ran the application with its **real configuration path** (`application.yml` + environment variables + the database from `docker-compose.yml`), because that path is not covered by the tests above. Details of the last run:

The script used a throw-away database from `docker-compose.yml` (port 55432) with random one-time passwords, started the application on port 18080 from the compiled classes with JDK 21, and removed everything afterwards. Results of the clean run:

| Check | Result |
|---|---|
| `docker compose config` without the owner password | stops with `Set STRESSGUARD_DB_OWNER_PASSWORD in .env` |
| Local database from the compose file | becomes `healthy` |
| Attributes of the application role created by `database/init/01_roles.sh` | superuser: false, bypass-RLS: false, create-db: false, create-role: false |
| Application started **without** a JWT secret | does not start (exit code 1), names `stressguard.security.jwtSecret` |
| Application started with a **too short** secret (5 characters) | does not start (exit code 1), names the same property |
| Application started with the real configuration | `/actuator/health` answers `200 UP` |
| First Super Admin from the two environment variables | created once; login answers 200 with role `SUPER_ADMIN` |
| Company registration with a password that contains the e-mail name | `400 WEAK_PASSWORD` |
| Company registration with a good password | `201`, role `ORG_ADMIN` |
| Invite an employee (development flag on) | `201`, activation token returned in the response |
| Activate the invitation, then log in as the employee | `204`, then `200` |
| Employee lists people | `403` |
| Company admin lists people | `200` |
| Super Admin lists people | `403` |
| Super Admin lists organisations | `200` |
| Request without a token | `401` |
| OpenAPI document | `200` |
| Direct database session as `stressguard_app`, no tenant context: `users`, `organizations`, `audit_logs` | 0 rows each, although the owner sees 3 users |
| The same session runs `DELETE FROM users` and `UPDATE audit_logs ...` | both refused: `permission denied` |
| The four secrets of the run (JWT secret, both database passwords, bootstrap password) searched in the application log | 0 occurrences |
| Clean-up | test application stopped, container and volume removed, port 18080 free |

**What the smoke test found:** the application starts and migrates the database *before* it notices a missing or short JWT secret (it never serves a request in that case). This is recorded as limit 16a in `SECURITY.md`.

**Honest notes about this check:**
- It took three runs. Run 1 was invalid: my script started the application with the computer's older Java 17, so nothing started; its two "refuses to start" results were false positives and are not counted. Run 2 was also partly invalid: the script used a password containing the e-mail name, which the application correctly refused, and the script's clean-up left the test application running until I stopped it by hand. Only run 3 is reported above.
- It is a manual check, run once. The script lives outside the repository (it contains paths of the development PC) and is **not** part of the automated suite.
- It ran from compiled classes, not from a packaged jar.

## 5. How to run

```powershell
cd backend
mvn verify                         # everything
mvn test -Dtest=ArchitectureTest   # one class
mvn test -Dtest="DatabaseSecurityTest,TenantIsolationTest"
```

Test reports are written to `backend/target/surefire-reports`.

## 6. What was NOT tested (do not assume it works)

- **Load and performance**: no load test, no latency numbers, no capacity statement. The in-memory rate limiter and the per-request database lookup were never measured under load.
- **More than one application instance**: not run; the rate limiter would not be shared.
- **Security testing by someone else**: no penetration test, no fuzzing, no automated vulnerability or dependency scan, no static analysis tool.
- **Browsers and any frontend**: there is none yet.
- **E-mail, password reset, MFA**: do not exist.
- **Waiting for real time to pass.** Expiry is tested by putting the stored expiry time into the past (refresh-token expiry, the 30-day hard end of a session, activation-token expiry) or by forging an already expired access token. Nobody waited 15 minutes, 7 days or 30 days. The 15-minute account lock timing was not tested by waiting either.
- **Backup, restore, migration of existing data, upgrade from an older schema**: the migrations were only ever applied to an empty database.
- **Other operating systems and database versions**: tests ran on Windows with PostgreSQL 16 only.
- **A real client address behind a proxy**: not tested (known limit 12 in `SECURITY.md`).
- **Code coverage** was not measured, so there is no coverage percentage. The tests were designed around the endpoint list and the security rules, not around a coverage number.
