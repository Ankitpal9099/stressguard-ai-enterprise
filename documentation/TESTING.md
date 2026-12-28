# Testing (Phase 3 and Phase 5; the AI engine of Phase 4 is in section 7; its connection to the backend is in section 8; the web screen is in section 9; Phase 1 data rights and safety net, with totals that are now out of date, is in section 10; the **latest totals are backend 302 (not re-run since 13l), web 391, engine 70** and the newest work is section 13m)

Everything on this page comes from real runs on the development PC (Windows 11, JDK 21, Docker Desktop, PostgreSQL 16 in a container). Nothing is estimated. At the end there is a list of what was **not** tested.

## 1. Result

```
mvn test  (backend), last full run, after the final change to any file (2026-12-26, after the connection to the AI engine)
Tests run: 256, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS      Total time: 01:14 min
```

Before the connection the suite had 222 tests (last run 57.9 s). The connection adds 34 tests and changes 7 existing ones (section 8a). The run time varies with the PC; these are measurements, not a promise. Phase 3 ended with 134 tests, Phase 5 added 88, the connection adds 34.

| Test class | Tests | Needs database | What it proves |
|---|---:|:-:|---|
| `ArchitectureTest` | 18 | no | module boundaries (also for the four wellness modules), no cycles, controllers never touch repositories or return entities, **only the retention code may create the background-job identity**, only platform access and start-up may create the platform scope; **the analysis module knows only shared, audit, consent and biometrics; only it uses the engine settings** |
| `SharedUnitTest` | 10 | no | random tokens, SHA-256 against a known test vector, e-mail normalising, the tenant context (restored after use, after an error, never leaks into another thread; the person and the job identity) |
| `ConfigDefaultsTest` | 4 | no | safe defaults apply when only the secret is given; the JWT secret has no default; retention has minimums; **the environment variable names written in the documentation really change the settings** (against the real `application.yml`) |
| `PasswordServiceTest` | 4 | no | Argon2id hash with the OWASP minimum cost and random salt, right/wrong password, password policy, decoy check |
| `FixedWindowRateLimiterTest` | 3 | no | rate-limit window logic with a fake clock |
| `RoleRulesTest` | 4 | no | who may assign which role |
| `SlugTest` | 4 | no | organisation slug generation |
| `DatabaseSecurityTest` | 18 | yes | row-level security, grants, composite keys and audit triggers on all 16 protected tables, **straight against PostgreSQL as the real application role** |
| `PersonalDataSecurityTest` | 15 | yes | **Phase 5, straight against PostgreSQL**: a person sees only their own rows and nobody else (not the organisation, not the platform scope); the consent log is append-only even for the owner; only the retention identity can delete summaries; read-only tables; value ranges; source/device rules; model cards; **a stored analysis result can be inserted and deleted by its own person only and never edited** |
| `MigrationTest` | 10 | yes | **Phase 5**: an empty database migrates to the latest version; all 16 specified tables exist; every table has a primary key; every foreign key of the new tables has an index; composite keys; forced row-level security; grants; **upgrade from version 3 with existing data**; migrating twice changes nothing |
| `StartOrderTest` | 3 | yes | **Phase 5**: with a missing or too-short secret the application stops **and the database stays empty**; with good settings it migrates and starts |
| `TenantIsolationTest` | 12 | yes | two companies try every endpoint on each other (including devices and the personal-data endpoints): no leak, no difference between "other company's id" and "id that does not exist" |
| `RbacTest` | 9 | yes | 6 roles x 42 endpoints (the three check-in endpoints included); no token = 401; suspension and role change act immediately |
| `AuthFlowTest` | 22 | yes | register, login, lockout, refresh rotation, theft detection, change password, headers |
| `TokenAttackTest` | 12 | yes | forged, expired, altered, `alg: none`, wrong algorithm, wrong issuer tokens |
| `StructureAndPeopleTest` | 14 | yes | branches, departments, invitations, role rules, last admin |
| `AuditTest` | 7 | yes | important actions are recorded with who did what; no password or token inside; failed logins do not reveal whether an e-mail exists; a failure that rolls back a request still leaves its trace; denied requests are audited; filtering and paging; no API changes or deletes audit rows |
| `RateLimitIntegrationTest` | 2 | yes | the sixth sign-in request within a minute gets 429 with `Retry-After` (limit set to 5 in this test); the limit covers only the auth endpoints |
| `PlatformAndDocsTest` | 5 | yes | the bootstrap Super Admin exists once with a hashed password and no other default account exists; health shows no details; no other actuator endpoint; OpenAPI document with bearer auth; CORS closed unless an origin is listed |
| `ConsentApiTest` | 9 | yes | **Phase 5** (four purposes since V9): consent per purpose; wrong policy version refused; same answer twice writes nothing; an old notice version no longer counts; withdrawal; the log keeps every decision |
| `DeviceApiTest` | 8 | yes | **Phase 5**: register, list with filters, rename, revoke (idempotent), unique active names, a revoked device cannot be renamed, another person's device is a 404 |
| `BiometricIngestionTest` | 21 | yes | **Phase 5**: consent required; person from the sign-in only; every range; all-or-nothing batches with `records[i].field` errors; limits (1 to 1000, future, too old, already rolled up); duplicates skipped and first write wins; the four source labels; listing with filters and paging; nothing of another person; audit holds counts only |
| `RetentionTest` | 6 | yes | **Phase 5**, at a fixed pretend date: old raw rows become one daily summary per person, day and source and are deleted (counts add up, gaps not counted); a second run changes nothing; daily summaries expire later; audit holds counts only; a failure rolls **everything** back and is reported; exactly one scheduled task exists with the daily schedule and no API can start it |
| `ApiContractTest` | 7 | yes | **Phase 5**: the OpenAPI description lists exactly the 50 real endpoints and describes every response; public/protected in the description matches the real rules; **one error shape** across 14 kinds of failure (400, 401, 403, 404, 405, 409 ...); `X-Request-Id` is echoed and a hostile id is replaced; every list has the same shape and limit; totals add up across pages |
| `AiEngineClientTest` | 10 | no | **Connection**: what the client refuses to start with (plain HTTP, half-set, short key, credentials in the address); how the address is built; the key never printed; what is sent (no id, no device, only signals; numbers stay numbers; a gap carries no values); engine absent, slow, redirecting, sending too much, or answering errors: always a clear error that repeats nothing the engine said |
| `CheckinApiTest` | 16 | yes | **Sleep and mood check-in (V9)**: saving needs its own consent (403 without it) while reading and deleting do not; a new day answers 201 and a second save of the same day 200 and replaces the whole day (an answer left out is removed); every value is checked (hours 0 to 24 with at most two decimals, answers 1 to 5; `2.5`, `3.0`, `"3"`, `true`, text and lists are refused, nothing is rounded); an empty note is refused; a smuggled `userId`, `orgId`, `source` or `version` is ignored and the source is always `USER_ENTERED`; days later than tomorrow(UTC) or older than 366 days are refused; the list is newest first, paged, filtered by `from`/`to`; a day that has no note answers 404 on delete; a person never sees another person's days (also not an administrator of the same company); the audit log holds the action but no value and no day; the platform operator has no check-ins and anonymous callers get nothing; the database itself refuses what the API never sends (checks), binds every row to its person by row-level security and refuses to rewrite the person, company, day or source; the OpenAPI description states the limits |
| `AnalysisApiTest` | 15 | yes | **Connection**: the good path (stored once, with its model card and explanation); only signals leave and the key travels in a header; both consents needed and the engine not called without them; withdrawing stops new analyses but results stay until deleted; not enough data and no data are honest answers and store nothing; real and demo data never mixed; a moment in the past ignores later summaries; impossible requests refused before anything is sent; a person or company named in the request is ignored; **17 kinds of untrustworthy engine answer** are refused and nothing is stored; engine errors give clear codes; **no database connection is held while the engine works**; the audit log holds counts, never the result |
| `AnalysisIsolationTest` | 2 | yes | **Connection**: colleagues, administrators, HR, another company and the Super Admin never see or delete a person's results; naming somebody else in the body, the address or headers changes nothing |
| `AnalysisLimitsTest` | 3 | yes | **Connection**, own application context with small limits: the sixth analysis in a minute is refused for that person only; a slow engine ends in a clear error within the time limit; more summaries than the limit sends the **newest** and says so |
| `AnalysisNotConfiguredTest` | 1 | yes | **Connection**, own context without engine settings: the application starts and the analysis answers 503 `ANALYSIS_NOT_CONFIGURED`; everything else works |
| **Total** | **256** | | 55 without a database, 201 with |

How the tests run: a single PostgreSQL 16 container is started by Testcontainers for the whole test run. Flyway applies the seven real migrations as an owner role. The application connects as `stressguard_app`, the same kind of restricted role used in production (not a superuser, no table ownership, no row-level-security bypass). The test passwords exist only inside that throw-away container. `MigrationTest` and `StartOrderTest` start extra throw-away databases of their own so they can begin with an empty one. The data in the tests is made up by the tests and labelled as such; no real device was connected.

## 2. The first runs were not all green (honest history)

### Phase 3: 134 tests, 4 failures on the first full run

| # | Failing test | Cause | Fixed in |
|---|---|---|---|
| 1 | `AuthFlowTest` - reusing an old refresh token | **A real defect in the code.** One theft incident wrote two `REFRESH_REUSE_DETECTED` alarms | the code (`AuthTx.rotate`): only a token that was *used* raises the alarm; a merely *revoked* token is refused quietly |
| 2 | `AuthFlowTest` - access token used as refresh token | the test expected 401 but the endpoint answers 400 for an over-long value | the test |
| 3 | `TenantIsolationTest` - search `q=_` | demo people are legitimately named like `HR_MANAGER Person` | the test |
| 4 | `TenantIsolationTest` - "audit list contains another company's id" | the id sat in the echoed path of an `ACCESS_DENIED` event (known limit 17 in `SECURITY.md`) | the test |

### Phase 5: four test failures, no defect in the application code

| # | Failing test | Cause | Fixed in |
|---|---|---|---|
| 1 | `PersonalDataSecurityTest` - a person cannot write rows for somebody else | my test expected the error code of row-level security (42501) but got the code of a check constraint (23514). The source/device trigger runs **before** the row-level-security check. The write was refused either way | the test: one case without a device for the row-level-security refusal, one with a device that expects the check constraint |
| 2 | `BiometricIngestionTest` - measured, simulated and typed-in | the test expected a JSON `null`; the API leaves empty fields out (`non_null` setting, by design) | the test (a helper that accepts "missing or null") |
| 3 | `ConsentApiTest` - a new person has given no consent at all | same cause as 2 | the test |
| 4 | `DeviceApiTest` - a person registers a device and sees it back | same cause as 2 | the test |

Failure 1 showed up in a first, smaller run of 69 tests (the database tests only). The first full run of Phase 5 was **214 tests, 3 failures** (numbers 2 to 4). After the fixes: 214 green, then 221 with `ApiContractTest` (which passed the first time), then 222 with the environment-name test. In every case it was test code that was wrong; no change to the application code was needed because of a failing test. One fact the tests made visible is worth knowing: a policy opened to the whole organisation is **not** caught by the API tests, only by the database tests, because the application filters by person as well (see the mutation check; that is the two walls working as designed).

## 3. Mutation check: can the tests actually fail?

A green result only means something if the tests would be red when the protection is missing. So protections were **broken on purpose, one at a time**, and the matching tests were run. A script applied each change, ran the tests, and restored the original file automatically (checked afterwards by comparing SHA-256 of the file before and after).

### Phase 3

| # | What was broken | Tests run | Result |
|---|---|---|---|
| 1 | Row-level security of `branches` and `departments` opened to everybody (`USING (true)`) | `DatabaseSecurityTest`, `TenantIsolationTest` (29) | **6 failures, all in `DatabaseSecurityTest`**. `TenantIsolationTest` stayed green because the service filter was still active |
| 2 | The service-level `org_id` filter removed from branches (row-level security intact) | `TenantIsolationTest` (11) | **11 passed.** Expected: the database layer alone still blocks every leak |
| 3 | Both removed together | `TenantIsolationTest` (11) | **6 failures**, for example another organisation's branch was returned (a real leak that the test caught) |
| 4 | `BRANCH_MANAGE` check on the branch controller weakened to `BRANCH_READ` | `RbacTest` (9) | **1 failure**: a BRANCH_MANAGER got `201` on `POST /branches` |
| 5 | "Token issued before the last password change is invalid" check skipped | `AuthFlowTest` (22) | **1 failure** |

### Phase 5

| # | What was broken | Result |
|---|---|---|
| 6 | The person-level read policy on `biometric_records` opened to the **whole organisation** | **Caught** by two tests in `PersonalDataSecurityTest` (`theOrganisationAsAWholeAndThePlatformScopeSeeNoPersonalRowsAtAll`, `aPersonSeesTheirOwnRowsAndNobodyElsesInEveryPersonalTable`). The API tests stayed green, because the service also filters by person. Two walls, each tested alone |
| 7 | The delete policy of `biometric_records` opened to everybody (`USING (true)`) | **Caught** by `aRawSummaryCanNeverBeEditedAndOnlyTheRetentionJobCanDeleteIt` |
| 8 | The source/device trigger removed | **Caught** by 3 tests in `PersonalDataSecurityTest` |
| 9 | The consent check removed from the ingestion service | **Caught** by 3 tests (`nothingIsAcceptedWithoutConsent`, `consentForSharingAggregatesDoesNotOpenTheDoorToIngestion`, `aConsentGivenForAnOlderNoticeNoLongerCountsAndMustBeRenewed`) |
| 10 | A second class (`DeviceService`) calls `TenantContext.systemJob(...)` | **Caught** by `ArchitectureTest.onlyTheRetentionCodeMayCreateTheBackgroundJobContext` |
| 11 | The start-order fix (`SettingsBeforeMigrations`) removed | **Caught**: 2 tests of `StartOrderTest` failed (the database was migrated although the secret was missing) |
| 12 | One environment variable name misspelt in `application.yml` | **Caught** by `ConfigDefaultsTest` |

After every one of these the changed file was restored and compared byte for byte.

**Honest notes about the mutation checks.** The first two attempts of the Phase 5 script were **invalid**: Maven never started (a wrong script path, then the wrong `bash` on Windows), and the script printed "NOT CAUGHT" with an empty test list, which is not a result. I noticed the empty summary, changed the script to report "DID NOT RUN" in such a case, and only the third run counts. One more planned change was defined but never run and is not claimed. Limits of the whole check: hand-picked changes, not a systematic mutation-testing tool (such as PIT); only some tables and rules were mutated, the rest is covered by direct tests that were not mutated.

## 4. Real-configuration smoke test (Phase 5 run)

The automated tests use test settings. A separate manual check runs the application with its **real configuration path** (`application.yml` + environment variables + the database from `docker-compose.yml`). The script used a throw-away database from `docker-compose.yml` (port 55432) with random one-time passwords, started the application on port 18080 from the compiled classes with JDK 21, and removed everything afterwards. Phase 5 run, one run, all expected results on the first attempt:

| Check | Result |
|---|---|
| `docker compose config` without the owner password | stops with `Set STRESSGUARD_DB_OWNER_PASSWORD in .env` |
| Local database from the compose file | becomes `healthy` |
| Attributes of the application role | superuser: false, bypass-RLS: false, create-db: false, create-role: false |
| Application started **without** a JWT secret, and with a **too short** one (5 characters) | does not start (exit code 1), names `stressguard.security.jwtSecret` |
| **The database after those two refused starts** | **0 tables, no Flyway history table** (this is the fix of limit 16a: before Phase 5, migrations ran first) |
| Application started with the real configuration | `/actuator/health` answers `200 UP`; migrations 1 to 6 applied; 20 tables in the schema (16 specified + `role_permissions`, `refresh_tokens`, `one_time_tokens`, `biometric_daily_summaries`) |
| First Super Admin from the two environment variables; company registration; invitation; activation; logins | as in Phase 3 (`201`, `204`, `200`; weak password `400 WEAK_PASSWORD`) |
| Employee lists people / admin lists people / Super Admin lists people / no token | `403` / `200` / `403` / `401` |
| Employee reads the consent state | both purposes `granted: false`, policy version 1 |
| Employee sends summaries **before** consent | `403 CONSENT_REQUIRED` |
| Employee gives consent, registers a simulator device, sends two summaries (one simulated, one typed in) | `201`, `{received 2, accepted 2, duplicates 0}` |
| Employee sends the same two again | `200`, `{accepted 0, duplicates 2}` |
| Invalid batch (heart rate 999, MEASURED from a simulator) | `400 VALIDATION_FAILED`, first error field `records[0].heartRateBpm` |
| Employee reads own summaries | `200`, 2 items |
| **Company administrator** reads summaries / lists devices | `200`, **0 items** each: the administrator sees nothing of the employee |
| Super Admin reads summaries | `403` |
| No token; another person's device id | `401`; `404` |
| OpenAPI document | `200`, **42** operations |
| Database as `stressguard_app`, no tenant context: `users`, `organizations`, `audit_logs`, `biometric_records`, `devices`, `consent_records` | 0 rows each; the owner sees 3 users, 2 summaries, 1 device, 1 consent row |
| Application role tries `DELETE FROM users`, edit the audit log, `DELETE FROM consent_records`, edit a measurement | all four: `permission denied` |
| **Owner** (even the owner) edits the consent log; stores a MEASURED record on the simulator device | refused by the triggers: "consent_records is append-only", "source MEASURED does not match device type SIMULATOR" |
| Audit rows of the two batches mention a heart value | 0 (2 batch events exist) |
| The four secrets of the run searched in the application log | 0 occurrences |
| Clean-up | test application stopped, container and volume removed, port 18080 free |

**Honest notes about this check:**
- It is a manual check, run once for Phase 5. The script lives outside the repository (it contains paths of the development PC) and is **not** part of the automated suite. It is an adapted copy of the Phase 3 script; the Phase 3 run needed three attempts (the first used the computer's older Java 17, the second a password containing the e-mail name), which is why only the last one was reported then.
- It ran from compiled classes, not from a packaged jar.
- The daily retention job did not run during it (it fires at 03:30). The retention logic is covered by `RetentionTest`, which calls it directly at a pretend date.
- The "audit rows mention a heart value" check searches for the words and a few numbers; it can only produce false alarms, not hide a value.

## 4b. Docker image smoke test (run once, 2026-12-26)

The image from `backend/Dockerfile` was started against the throw-away database from `docker-compose.yml`, with random one-time passwords, and given the same account and privacy checks as in section 4.

| Check | Result |
|---|---|
| Build (`docker build -t stressguard-backend:local backend`, base images already downloaded) | succeeded in about 33 s; image 433 MB |
| User inside the image | 10001 (not root); no `STRESSGUARD_*` value baked into the image config; none of the four run secrets found in `docker history` or `docker inspect` of the image |
| Start without a JWT secret / with a 5-character one | exit code 1 both times, database still empty (0 tables, no Flyway history table) |
| Start with a 512 MB memory limit, read-only root file system, all Linux capabilities dropped, `no-new-privileges` | health `UP` after about 12 s; Docker health check `healthy`; writing to the application folder refused |
| Java inside the image | OpenJDK 21 |
| Same flow as section 4 (migrations 1-6, 20 tables, logins, role checks, consent, ingestion, privacy, 42 OpenAPI operations, database-level refusals) | every result as expected |
| Memory used after those requests | 374 MiB of the 512 MiB limit (73%); no out-of-memory kill. **This is not a load test.** |
| Stop with `docker stop` (SIGTERM) | ended in 1 s, exit code 143, graceful-shutdown lines in the log |
| The four run secrets searched in the container log | 0 occurrences |
| Clean-up | test containers and database volume removed, port 18080 free |

**Honest notes about this check:**
- It is a manual check, run once, on one Windows PC with Docker Desktop (amd64). The script lives outside the repository and is not part of the automated suite.
- Tests are **not** run while the image is built (`-Dmaven.test.skip=true`; Testcontainers needs a Docker daemon). Run `mvn verify` first. The 222 tests ran against the source, not against the image.
- The database was the local PostgreSQL 16 container, not a managed database service.
- Docker printed a warning that it could not read the git commit for the image labels (the project folder path is too long for it). It only affects image labels; `git fsck` of the repository was clean.
- Nothing was run on a hosting platform, behind a proxy, or with more than one instance.

## 4c. Docker image smoke test 2: the start-up script (run once, 2026-12-26)

Section 4b tested the first image. Afterwards `backend/docker/entrypoint.sh` and the PostgreSQL client were added to the image (446 MB), so the image was tested again, **started the way Render will start it**: a connection string and no JDBC URL, `STRESSGUARD_INIT_APP_ROLE=true`, and the restricted database role deliberately dropped first (as on a fresh managed database). Same hardened run (512 MB, read-only root file system, capabilities dropped).

| Check | Result |
|---|---|
| Role missing before the start | 0 rows in `pg_roles` for `stressguard_app` |
| Start-up script | built the JDBC URL from the connection string (host, port, name only), created the role, started Java; health `UP` after about 12 s; Docker health check `healthy` |
| Role attributes afterwards | superuser false, bypass-RLS false, create-DB false, create-role false, can log in true |
| User and password inside the connection string | ignored: the string contained a made-up user and password, the migrations were written by the real owner |
| Same flow as section 4 (migrations 1-6, 20 tables, logins, role checks, consent, ingestion, privacy, 42 OpenAPI operations, database-level refusals) | every result as expected |
| `docker restart` (role now exists: refresh path) | healthy again, Super Admin login 200, role attributes unchanged, script message appeared twice in total |
| Secrets (JWT secret, both database passwords, admin password) searched in the container log and in the image layers and config | 0 occurrences |
| Memory after the requests | 370 MiB of 512 MiB (72%), no out-of-memory kill. **Not a load test.** |
| `docker stop` | ended in 1 s, exit code 143, graceful-shutdown lines in the log |
| Wrong owner password | container stopped, exit code 2, Java did not start, message from the database, no secret in the log |
| Owner **without** the CREATEROLE privilege | container stopped, exit code 3, Java did not start, message `permission denied to alter role`, no secret in the log |
| `STRESSGUARD_INIT_APP_ROLE=true` with no database address | exit code 64 and a clear message |
| Clean-up | test containers and database volume removed, port 18080 free |

**Honest notes about this check:** same as 4b (manual, one run, local PostgreSQL 16 where the owner is a superuser). It does **not** prove that Render's database user has the CREATEROLE privilege: the failure case above shows what happens if it does not. The script was written and tested once; it passed on the first run.

## 4d. Test copy on one PC through a public link (checked 2026-12-26)

The image from 4c ran on one PC with a throw-away database and `cloudflared` (a Cloudflare quick tunnel). `cloudflared` was downloaded from Cloudflare's official GitHub release; its SHA-256 matched the release notes and Windows reported a valid signature from Cloudflare, Inc. before it was run. The checks below went through the public `https://...trycloudflare.com` link, read-only or refused on purpose.

| Check | Result |
|---|---|
| `/actuator/health` | HTTP 200, `UP` |
| HTTPS certificate | accepted without any "ignore certificate" option |
| `/v3/api-docs` and the Swagger page | HTTP 200 (public: known limit) |
| `/api/v1/users` and `/api/v1/biometrics` without a token | HTTP 401 |
| Login with unknown e-mail and password | HTTP 401 |
| Register with the password `weak` | HTTP 400 `WEAK_PASSWORD`; users in the database stayed 0 |
| Stop and start with the helper scripts | everything stopped (link, app, database); started again, healthy, with a **new link**; the old link answered HTTP 530 |

**Found while checking, not fixed:** error responses produced by the security layer (for example the 401) declare `Content-Type: application/problem+json;charset=ISO-8859-1`. The messages are plain English, so nothing is garbled today, but the character set should be UTF-8.

**Honest notes:** the full account and privacy flow of 4c was **not** repeated through the tunnel, and no write was made through it. The tunnel was not load-tested. The link is public, and company registration is open to anyone who has it.

## 4e. Docker image smoke test 3: Neon/Vercel style start-up options (run once, 2026-12-26)

Script `smoke-docker3.sh` (kept outside the repository): own network and containers, throw-away PostgreSQL 16, random one-time passwords, the app container hardened as before (512 MB, read-only root, all capabilities dropped). Image 445 MB, user 10001.

| Case | What was started | Result |
|---|---|---|
| A (regression) | Render style: connection string with a made-up user and password inside, owner in separate variables, role step on | healthy; role attributes `false|false|false|false|true`; migrations written by the real owner, not the made-up user; URL line says `sslmode not set` |
| B | Neon style: string in `DATABASE_URL_UNPOOLED` with `?sslmode=disable&channel_binding=require`, read through `STRESSGUARD_DB_CONNECTION_STRING_VAR`, owner login **only** from the string (no owner variables passed), role step on | healthy; log says `sslmode disable` and `owner login taken from the connection string`; 0 owner variables were passed to the container; application connections using SSL 0 of 2 (the server has SSL off, as expected) |
| D1 | `sslmode=require` against a server **without** SSL, role step on | exit code 2, psql says `server does not support SSL, but SSL was required`, Java was not started |
| D2 | same, role step off | exit code 1, the Java application says `The server does not support SSL`: the JDBC URL carries `sslmode=require` |
| F (7 wrong settings) | variable name with `;`, name starting with a digit, named variable not set, owner-from-string without a string, `%`-escapes in user or password, unknown sslmode, string without database name | all 7 stop at once with exit code 64 and a clear one-line message |
| Secrets | the one-time passwords and the JWT secret in all captured logs | 0 occurrences |

**Not tested:** the **encrypted success path** (case E). The PostgreSQL image has no `openssl`, so no test certificate could be made and the run was skipped. That `sslmode=require` really connects with TLS was therefore **not** shown locally. It was shown later, by the real Neon database (section 4f): the first deploy connected to it with `sslmode=require` through both psql and the JDBC driver.

**Found while checking, not an application bug:** Git inside Docker's build reports `Filename too long` / `loose object ... is corrupt` because the working folder path is about 270 characters, longer than the classic Windows limit of 260. `git fsck --full` with long paths switched on is clean. It affects only image labels.

## 4f. Test copy on Vercel with a Neon database (run 2026-12-26, first deploy failed)

**What was deployed:** the backend image from `backend/Dockerfile`, built by Vercel's Container Runtime (beta, Hobby plan), project `stressguard-api`, with a free Neon database `stressguard-db` (PostgreSQL 18.7, US East) made through Vercel's marketplace. Deployed by hand with `vercel deploy --prod` from the `backend` folder. The Dockerfile needed no change: Vercel's builder accepted `RUN --mount=type=cache` and `COPY --chmod`, and the build took about 44 seconds. Setting values are not written here; the names are listed in `DEPLOYMENT.md` section 6.

**Deploy 1: failed.** The build worked, but every request answered `500 FUNCTION_INVOCATION_FAILED`. The runtime log showed the start-up script stopping with `ERROR: permission denied to alter role` (exit code 3), and in one copy `duplicate key value violates unique constraint "pg_authid_rolname_index"`. Vercel had started three copies at the same moment (`/`, `/favicon.ico`, `/favicon.png`).

**Cause and reproduction.** Two defects in the role step of `entrypoint.sh`:

1. `ALTER ROLE ... NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD ...` repeats attributes the owner may not change when it does not hold them itself. Neon's owner can create roles (CREATEROLE, CREATEDB) but is not a superuser and has no BYPASSRLS or REPLICATION. The database refuses the whole statement.
2. `CREATE ROLE` was not safe against several copies starting together.

Script `smoke-neon-owner.sh` (kept outside the repository): a throw-away PostgreSQL 16 with an owner that has only CREATEROLE and CREATEDB, connections through the container's own address so that passwords are really checked. **The old script: 8 passed, 7 failed**, with the same two error messages as on Vercel (this also showed that the first version of my test trusted loopback connections and so checked no passwords; that was fixed before the new run).

**Fix:** the step now creates the role without extra rights (safe if it already exists), sets only login and password, **checks** afterwards that the role has none of superuser, CREATEDB, CREATEROLE, BYPASSRLS, REPLICATION and stops with a clear message if it has, and tries up to 3 times.

| Case (Neon-like owner unless stated) | Result with the new script |
|---|---|
| A fresh database | role created, no extra rights, can log in with the password; Java started |
| B second start with a new password | new password works, old one is refused |
| C five copies start at the same moment | all 5 reach Java; role correct; login works |
| D role already has CREATEDB | refuses to start (exit 3, Java not started) with `the restricted role has more privileges than allowed ...`, after 3 tries |
| E superuser owner (local and Render style) | works |
| F wrong owner password | stops after 3 tries (exit 2), the password is not printed |

**15 of 15 checks passed.** The 222 application tests were not re-run (no application code changed).

**Deploy 2 (with the fix): worked.** Checked through the public link:

| Check | Result |
|---|---|
| first request after the deploy (`/actuator/health`) | **200 after 15.5 s** (cold start; log: application started in 17.4 s) |
| health on a warm copy | 200 in about 0.8 s |
| Swagger page, OpenAPI description | 200 (30 `/api/v1` paths) |
| `/api/v1/users` without a token | 401 |
| wrong login | 401, body says `Invalid e-mail or password` |
| register with a 3-character password | 400 `WEAK_PASSWORD` |
| `/actuator/env`, `/metrics`, `/beans` | 401 (only `health` and an empty `info` are public) |
| HTTPS | valid certificate (curl without `-k`), HSTS, `nosniff`, `X-Frame-Options: DENY` |
| Flyway in the log | schema at version 6, up to date, no migration needed after the first copy applied them |

**What this proves:** a real managed database that **demands TLS** accepted the connection with `sslmode=require` through psql and through the JDBC driver (with `require` the traffic is encrypted but the server certificate is not checked). The named-variable setting, the owner login from the connection string and the role step all work against Neon.

**Idle behaviour (measured once):** after about 6.5 minutes without any request the next request answered `200` after **19.2 s** (the application had been stopped and started again, and the Neon database may have had to wake as well; the two were not measured separately). The request right after it took 0.3 s. So a visitor who comes after a pause waits about 15 to 20 seconds. One run each; not a statistic.

**Not tested:** any load; real data (none may be put in this copy); backup or restore (Neon's free plan has a short history window; not checked); that the rate limiter counts the visitor and not Vercel's proxy; the account flows through this link (no account was created; nothing was written by the checks above, but this was not looked at in the database); the database's own cold start after a long idle period, apart from what is in the numbers above; Hobby plan terms for a company-named account (not read).

## 5. How to run

```powershell
cd backend
mvn verify                         # everything
mvn test -Dtest=ArchitectureTest   # one class
mvn test -Dtest="DatabaseSecurityTest,PersonalDataSecurityTest,MigrationTest"
```

Test reports are written to `backend/target/surefire-reports`.

## 6. What was NOT tested (do not assume it works)

- **Load and performance**: no load test, no latency numbers, no capacity statement. This includes the ingestion endpoint with 1000 records, the paged lists on large tables, the indexes (their usefulness was never measured with a query plan on realistic volumes) and the retention statement. The tests use a few hundred rows at most.
- **The scheduled run itself.** `RetentionTest` proves that exactly one daily task is registered and that running the logic works. Nobody waited for 03:30 and watched it fire.
- **A real wearable.** Nothing in this phase talks to a device. The tests send made-up records, labelled `SIMULATED` or `USER_ENTERED`.
- **More than one application instance**: not run. The rate limiter is not shared; two retention jobs on two instances are safe by design (the second finds nothing) but were not tested.
- **Security testing by someone else**: no penetration test, no fuzzing, no automated vulnerability or dependency scan, no static analysis tool.
- **Browsers and any frontend**: the backend's own tests use none. The web screen (`web/`) has its own tests and browser checks in section 9, with its own list of what was not tested.
- **E-mail, password reset, MFA, erasure and export of a person's data**: do not exist.
- **Waiting for real time to pass.** Expiry is tested by putting the stored expiry time into the past or by forging an already expired token, and the retention job runs at a pretend date. Nobody waited 15 minutes, 7 days, 30 days or 90 days. The 15-minute account lock timing was not tested by waiting either.
- **Backup, restore**: not tested. Upgrade from an older schema **is** now tested (`MigrationTest`: version 3 with data to version 6, existing rows kept), but only from version 3 and only with the small data set the test creates.
- **Other operating systems and database versions**: tests ran on Windows with PostgreSQL 16 only. The Docker image was run only on Windows with Docker Desktop (amd64), not on a hosting platform.
- **Memory under load**: 374 MiB of 512 MiB were used after a handful of requests. Nobody measured it with many users or with the retention job running on large tables.
- **A real client address behind a proxy**: not tested (known limit 12 in `SECURITY.md`).
- **Code coverage** was not measured, so there is no coverage percentage. The tests were designed around the endpoint list and the security rules, not around a coverage number.

## 7. AI engine (Phase 4, first version; run 2026-12-26)

Real runs on the development PC (Windows 11, Python 3.12.10, numpy 2.5.5, fastapi 0.168.0, pydantic 2.14.4, pytest 9.2.0). No database, no network, no real device, no real person. The data is **made up** by `ai-engine/tests/simulation.py` and labelled `SIMULATED` (two tests label made-up data `MEASURED` or `USER_ENTERED` on purpose, to exercise the real-data branch of the code).

**What these tests can and cannot show.** They show that the code does what its documentation says. They say **nothing** about how right the engine is about real people. That has not been measured.

### 7a. Result

```
python -m pytest   (in ai-engine)
70 passed
```

| File | Tests | What it proves |
|---|---:|---|
| `test_units.py` | 32 | field ranges are the backend's ranges; time zones are required; a gap cannot carry values; unknown fields are refused; a row exactly as the backend returns it is accepted and its `id`, `deviceId`, `receivedAt` change nothing and are never repeated; the baseline resists extreme values, has a floor and needs enough values and enough days; each signal moves the index in the right direction (lower HRV and lower skin temperature raise it); one wild value is capped; the index is bounded and increasing; weights add up to 1; trend finds a rising pattern, calls a flat one stable and refuses with too few days; suggestions never contain a number and a HIGH result points to a professional; the model card claims no validation |
| `test_engine.py` | 24 | end to end: calm person gets LOW; stronger injected episodes give higher indices; the explanation adds up exactly to the combined deviation; **no number** with too short a baseline, too few days, movement, only gaps, only low-quality readings, or typed-in-only history; movement and gaps cannot hide each other; movement and typed-in values stay out of the baseline; unknown activity lowers confidence and says so; SIMULATED and MEASURED are never mixed; the current window never leaks into the baseline; same input, same answer; input not changed; `asOf` ignores later records; more signals and a longer baseline raise confidence; a missing signal is listed as not used; single-signal and combination anomalies |
| `test_api.py` | 11 | health and model card public; analyze needs the key and fails closed without one (also with a too short key); response shape in camelCase; validation errors name the field but never repeat the value; mixed sources give 422; not enough data gives 200 with a reason and no number; request ids; one error shape; oversized body gives 413; **the log never contains measured values or the key**; OpenAPI published |
| `test_packaging.py` | 3 | the two dependency lists (Vercel reads `pyproject.toml`, the Docker image reads `requirements.txt`) carry exactly the same pins; the packages the engine imports are listed; the Vercel entrypoint is the real application. Added after the first live deploy found a problem (section 7f) |

### 7b. How the first runs went (honest history)

- First full run: **1 failure**, a mistake in my test (`asOf` pointed at a moment with no readings, and the engine correctly answered `NO_CURRENT_DATA`). Test corrected, and extended to check that case too.
- Second run: **1 failure**, again my test: it tried to build a record of 3,465 bpm, which the engine's own range check (the backend's range, 20 to 250) refused. Test changed to the largest accepted value, 250 bpm.
- Then 65 tests passed.
- **A real defect found while writing these documents, not by a test:** the engine's schema refused the fields `id`, `deviceId` and `receivedAt` that the backend's rows carry, so a row passed through unchanged would have been rejected with 400. Fixed (the three fields are accepted and ignored) and covered by a test. 67 tests passed; 3 more were added later (section 7f), 70 in total.

### 7c. Mutation check: can the tests actually fail?

Twelve deliberate breaks, one at a time, each in a throw-away copy (`scratchpad` script, not part of the repository):

| Break | Caught by |
|---|---|
| HRV direction flipped | `test_at_the_baseline_the_index_is_low_and_directions_are_right` |
| typed-in values allowed into the baseline | `test_typed_in_values_never_enter_the_baseline` |
| movement not removed from the baseline | `test_movement_in_history_is_kept_out_of_the_baseline` |
| simulated and measured allowed to mix | `test_mixed_sources_are_refused_with_422` |
| no refusal while the person is moving | `test_movement_means_no_estimate` |
| current window leaks into the baseline | `test_the_current_window_never_leaks_into_the_baseline` |
| confidence always 1 | `test_unknown_activity_is_allowed_but_lowers_confidence_and_says_so` |
| wrong API key accepted | `test_analyze_needs_the_key_and_fails_closed_without_one` |
| validation errors repeat the submitted value | `test_an_invalid_request_names_the_field_but_never_repeats_the_value` |
| gaps counted as readings | `test_gaps_do_not_hide_movement` (**missed on the first run**: gaps carry no values, so they cannot change the score, but they dilute the movement check; this test was added and the break is now caught) |
| model card claims clinical validation | `test_health_and_model_card_are_public_and_honest` |
| minimum baseline size removed | `test_baseline_needs_enough_values_and_enough_days` |

First run 11 of 12 caught, second run **12 of 12**.

### 7d. The real server, called over HTTP (one run, one PC)

The engine was started as a real server (`uvicorn`, port 8765, a random 64-character key that was never printed) and called with Python's `urllib`, then stopped. 11 checks, all passed, plus a check that the key never appeared in the server's output:

- `/health` 200 `UP`, `analysis: READY`; no `Server` header; `Cache-Control: no-store`; `X-Content-Type-Options: nosniff`; `X-Request-Id` present.
- `/v1/model` public; `clinicallyValidated: false`; `accuracy: not measured`.
- `/v1/analyze` without key and with a wrong key: 401.
- Three analyses of made-up people with 1,215 records each (8 days of resting history plus 15 minutes): calm **18.7 (LOW)**, confidence 0.86; injected half-episode **82.9 (HIGH)**, confidence 0.76, 1 anomaly; injected full episode **97.5 (HIGH)**, confidence 0.73, 4 anomalies. All three labelled `SIMULATED`. Each answered in 38 to 57 ms (one request at a time; **this is not a load test**). The request was 362 KiB.
- 30 records only: 200 `INSUFFICIENT_DATA`, `prediction: null`, reason `BASELINE_NOT_READY`.
- A heart rate of 999.5: 400, and the value is not in the answer. SIMULATED mixed with MEASURED: 422.

### 7e. How the code behaves on made-up people (`evaluation/simulated_sensitivity.py`, 200 people, deterministic)

**Not accuracy.** The episode size and the noise are numbers I invented. The invented world is tidy: noise is independent from minute to minute, so a 15-minute median is much more exact than a real one. A 0 % false-alarm rate here is an artefact of that.

| Condition | Result |
|---|---|
| Calm person | 100 % LOW (index median 12.8, 5th to 95th percentile 9.6 to 16.3); 0 % anomalies; trend STABLE 94 %, RISING 2.5 %, FALLING 3.5 % (the 6 % wrong trend labels come from day-to-day noise: the trend threshold is 1 index point per day) |
| Injected episode, strength 0.10 / 0.25 / 0.50 / 1.00 | labelled MODERATE or HIGH in 0 % / 92.5 % / 100 % / 100 % (HIGH: 0 % / 0 % / 98 % / 100 %). **The index is very jumpy**: nothing at 0.10, almost everybody at 0.25 |
| Only heart rate available (strength 0.5) | still detected 100 %, but mean confidence only 0.16 |
| Heart rate + HRV only | mean confidence 0.48 |
| Noise twice as large | detection 99.5 %; confidence 0.86 (confidence does **not** drop with noisier signals; it measures data sufficiency, not signal noise) |
| Baseline of only 4 days | mean confidence 0.48 |
| "Off day" without any stress, every signal 0.5 / 1.0 / 1.5 normal spreads away from usual | MODERATE or HIGH in 0 % / 5.5 % / 12 %; HIGH in 0 % / 0 % / 1 %; an anomaly flag in 0 % / 0 % / 21 % |

What this tells us: the code finds a change that is built into the made-up data, refuses when the data is thin, and starts to give false alarms when a whole day is simply different from usual. It does **not** tell us how often a real person's index is right.

### 7f. The live copy on Vercel (run 2026-12-26; two deploys failed first)

`https://stressguard-ai-engine.vercel.app`, checked over the internet with the same script as 7d (a key made in the same shell session, never printed, never saved). **15 checks, all passed** on the third deploy:

- `/health` 200 `UP`, `analysis: READY`; HTTPS with HSTS; `Cache-Control: no-store`; `X-Content-Type-Options: nosniff`; `X-Request-Id`.
- `/v1/model` public, not clinically validated, accuracy not measured; `/openapi.json` served.
- `/v1/analyze` without a key and with a wrong key: 401.
- The same three made-up people as on the PC: **18.68 (LOW), 82.91 (HIGH), 97.46 (HIGH)**, confidence 0.86 / 0.76 / 0.73, all labelled `SIMULATED`. The numbers match the PC to the second decimal, so Vercel's Linux runtime (python3.12, the pinned library versions) computes the same results as Windows for these three cases.
- 30 records only: 200 `INSUFFICIENT_DATA`, no number. Heart rate 999.5: 400, value not echoed. SIMULATED mixed with MEASURED: 422. Unknown path: 404 in the standard error shape.
- **Speed (one run each, from this PC to Vercel's Mumbai region, not a load test):** the first request after a new deploy took 0.5 s; a plain `/health` took 250 to 330 ms (mostly the network and the TLS handshake); an analysis of 1,215 records (362 KiB sent) took 1.2 to 1.4 s round trip. A **cold start after a long idle period was not measured** (the engine had been idle only about 2 minutes when tried).
- **Runtime logs** (Vercel's own log of the live deployment, 4 analysis records): each line holds a request id, the number of records and the status. No measured value, no key.

What went wrong first, in order:

1. **Deploy 1 failed at the build**: "No FastAPI entrypoint found". Vercel had chosen its Python runtime, not the Dockerfile, and wanted to know where the application object is. Fixed with `pyproject.toml` (`[tool.vercel] entrypoint`).
2. **Deploy 2 built in 6 s but every request returned a 500** (`FUNCTION_INVOCATION_FAILED`). The runtime log said `No module named 'fastapi'`: once `pyproject.toml` exists, Vercel ignores `requirements.txt`, so nothing was installed. The broken copy was public and answered 500 to every request until deploy 3 replaced it (a few minutes). The check script found the failure at once.
3. **Fixed** by listing the pinned dependencies in `pyproject.toml`, and `tests/test_packaging.py` (3 tests) now fails if that list and `requirements.txt` ever differ.

### 7g. NOT tested (do not assume it works)

- **Anything about real people**: accuracy, sensitivity, specificity, calibration of the 0 to 100 scale and the three levels, bias between groups, different sensors. No labelled data exists.
- **Load and performance**: one request at a time on one PC. No concurrency, no memory measurement, no limit for the largest request (20,000 records) was run.
- **The Dockerfile** was never built, not even once: the base image `python:3.12-slim` is not on this PC and was not downloaded without asking. The live copy does **not** use it (Vercel's Python runtime runs the code), so the live check says nothing about the image.
- **The connection to the backend** is tested in section 8 (its own list of what was not tested is 8g).
- **Per-user authentication**: there is one shared key. The key was replaced once on 2026-12-26 (section 8f); the new live key cannot be read back (nobody holds it).
- **Cold start after a long pause, free-plan limits, abuse** (no rate limit, wrong keys are accepted as requests), and **Vercel's Python runtime under concurrency**: not tested.
- **Other Python or library versions**: only the exact versions listed in `requirements.txt` were used.
- **Code coverage** was not measured.

## 8. The connection of the backend to the AI engine (run 2026-12-26)

### 8a. The checkpoints that had to change (and the first run)

The main code was written first and the whole suite was run **before** any test was touched: **222 tests ran, 10 failed.** Every failure was a deliberate checkpoint of the form "the schema or the list of endpoints changed, say so on purpose", not a bug. Each was then changed with a reason:

| Existing test | Why it failed | What changed |
|---|---|---|
| `ArchitectureTest` (1 test, 2 violations) | two new controllers in a module it did not know | the allowed modules; two new rules (analysis knows only 4 modules; only analysis uses the engine settings) |
| `MigrationTest` (4) | now 7 migrations; 15 more permission rows; one more allowed `DELETE` table | the counts and the list of tables with `DELETE` (the same upgrade test failed a second time later, on the model card row, see 8b) |
| `PersonalDataSecurityTest` (1) | "nothing may insert into `stress_predictions`" is no longer true | replaced by a stronger test: own insert and delete work; a colleague's, another company's, the job's, no context, and any `UPDATE` are refused |
| `RbacTest` (1) | three new endpoints | three rows (all `SELF_SERVICE`); every person role also gets the new consent |
| `TenantIsolationTest` (1) | three endpoints not yet in the isolation list | listed, and **really covered** by `AnalysisIsolationTest` (not just listed) |
| `ApiContractTest` (1) | 45 endpoints | the count |
| `ConsentApiTest` (1) | three purposes | the count |

### 8b. Mistakes of mine along the way (all in test code or test setup)

- First full run of the new tests: **256 tests, 2 problems.** (1) `MigrationTest.upgradingFromVersion3...` still expected `model_versions` to be empty after the upgrade; V7 puts the model card there. (2) `AnalysisNotConfiguredTest` did not start: it tried to blank the engine address in a second `@DynamicPropertySource`, but the base class's one was applied after and won, so the application saw an address without a key and (correctly) **refused to start**. The base class now passes the address through a placeholder, and the test writes its own full settings.
- Two compile errors (a constant in the wrong class; a role passed where text was expected).
- `FakeEngine` (a small HTTP server on this PC) answers with **recordings of the real engine** (`src/test/resources/engine/*.json`, made by running the Python code on made-up people), not invented answers, so the Java side is tested against the real contract.

### 8c. Mutation check: 14 deliberate breaks of the new code, 14 caught

Each break was put into the real code, the relevant tests were run, and the code was put back (its SHA-1 was compared before and after).

| # | Break | Caught by |
|--:|---|---|
| M01 | no `STRESS_ANALYSIS` consent check | `AnalysisApiTest` (2 tests) |
| M02 | no `BIOMETRIC_PROCESSING` check in the analysis | `AnalysisApiTest` |
| M03 | an unregistered model is accepted | `AnalysisApiTest` (untrustworthy answers) |
| M04 | the clinical claim is not compared with the registry | same |
| M05 | the data family of the answer is not checked | same |
| M06 | the index range is not checked | same |
| M07 | the device id leaves with the signals | `AiEngineClientTest`, `AnalysisApiTest` |
| M08 | redirects are followed | `AiEngineClientTest` (2 tests) |
| M09 | the index goes into the audit log | `AnalysisApiTest` |
| M10 | demo readings are sent as real ones | `AnalysisApiTest` |
| M11 | a database connection is held during the engine call | `AnalysisApiTest` |
| M12 | the application role may `UPDATE` stored results (V7) | `PersonalDataSecurityTest` |
| M13 | the newest records are dropped instead of the oldest | `AnalysisLimitsTest` |
| M14 | the per-person limit is never applied | `AnalysisLimitsTest` |

These are the breaks I thought of; a break nobody thought of can still survive.

### 8d. The real thing on this PC (22 of 22 checks)

The real backend (the built jar), the real Python engine (uvicorn) and a throw-away PostgreSQL 16 container, all started and stopped by one script with random secrets that were never printed. Three made-up people (two on a SIMULATOR device, one on a made-up band): the backend's answer was **identical to the engine's own answer for the same records** (index, level, confidence, explanation), for example 19.87 LOW and 97.44 HIGH for the SIMULATED people (the numbers differ slightly from section 7 because heart rate is stored as a whole number, so the same rounding was used on both sides). Also checked: the model card in the database equals the engine's own card; without the second consent every analysis is refused; too little history gives `INSUFFICIENT_DATA` and stores nothing; no data gives `NO_RECORDS` without calling the engine; a person reads and deletes only their own results; withdrawing the consent refuses new analyses; **with the engine stopped the answer is `503 ANALYSIS_UNAVAILABLE` in 0.05 s and nothing is stored**; the audit log holds counts only; the engine key and the passwords appear in no log. Each analysis of 1,215 summaries took 0.07 to 0.18 s end to end on this PC.

### 8e. The live test copies (16 of 16 checks)

Backend `https://stressguard-api.vercel.app` and engine `https://stressguard-ai-engine.vercel.app`, after the key was replaced and both were deployed again (`DEPLOYMENT.md` section 8). One made-up demo person with 1,215 `SIMULATED` summaries on a SIMULATOR device (a second one with 30 summaries was added for the later warm check). Nothing was labelled `MEASURED` on the live copy: that would pass made-up numbers off as readings.

- The live engine refuses a call without a key and with a wrong key (401); `/health` and `/v1/model` work.
- The live backend refuses the analysis without the second consent (403), then answers 201 with **97.44 HIGH, identical to the same code run locally** (the live engine key is unknown to this script, so the comparison is with a local copy of the same code, not with a direct call to the live engine). Labelled `SIMULATED`, model card attached, `clinicallyValidated: false`, disclaimer present.
- Two analyses were listed and deleted by the person; after withdrawing the consent the analysis is refused. The live OpenAPI description lists **45** endpoints.
- **Speed** (both services warm, from this PC): the first analysis took 0.89 s, the second 0.46 s. About half an hour later both were **still warm** (backend health 0.5 s; an analysis that had to call the engine 0.39 s), so a **real cold start of the pair, and Vercel's time limit for a long call, were not measured**. (After a deploy the backend alone needed 15 to 19 s to start in earlier checks, section 4f.)
- **Runtime logs** of both projects (last 30 minutes, 2 and 110 lines): the engine logs a request id, the number of records and the status; the backend logs start-up lines and the web server's first-request lines from the health check, nothing from the analyses. No 64-character key, no `heartRate`, no `stressIndex`, no index value, no password, no e-mail address, no `Authorization`. The backend's start-up log does print the database host name (known limit 41 in `SECURITY.md`).

### 8f. Key replacement

The old engine key was unreadable, so a new random key was made in memory and set on both projects without being printed or saved (`DEPLOYMENT.md` section 8). `vercel env update` and `vercel env add` worked without a human approval; no setting was removed. This shows that replacing the key works. It does **not** show what happens to a request that arrives between the two deployments (it would be refused with 502, by design).

### 8g. NOT tested (do not assume it works)

- **Real people, real wearables, real accuracy**: nothing about whether the index means anything for a person.
- **Load, many people at once, the largest analysis**: the biggest live analysis had 1,215 summaries; the limit is 12,000 (about 2.8 MB). Vercel's time limit for long calls on the free plan was not reached and not measured.
- **The rate limit across several backend instances** (it is per instance, in memory) and its behaviour after a restart.
- **A wrong or old key on the live pair** (refused by the engine; the backend turns the 401 into 502): covered on this PC by the fake engine, not live.
- **TLS details** between the two Vercel services (certificate checks are the JVM's defaults) and the platform's own network paths.
- **The `Dockerfile` of the engine** (never built) and the backend image after this change (the jar was built and run directly; the live copy builds its own image from the backend `Dockerfile` and worked).
- **Several analyses at the same moment for the same person** (no test starts two at once).
- **Code coverage** was not measured.

## 9. The web screen (run 2026-12-27)

Real runs on the development PC. The unit tests need only Node (v26 here; no packages). The browser checks used the browser pane of the desktop app, which is **one** browser (a Chromium-based one). All data is made up and labelled `SIMULATED`.

### 9a. Unit tests: 101 at first (115 after the install files, 168 after the band step; see 9g and 9h), all passing

```
cd web
node --test "test/*.test.mjs"
tests 101, pass 101, fail 0
```

| File | Tests | What it checks |
|---|--:|---|
| `format.test.mjs` | 10 | numbers, dates, dial and chart geometry (including the 66 and 33 lines and the gutter) |
| `demo.test.mjs` | 11 | the made-up person: ranges, same seed gives the same data, different seeds differ, only `SIMULATED`, batches of at most 1,000 |
| `api.test.mjs` | 15 | the backend client: bearer header, **one** renewal for parallel 401s, token rotation, error shapes, time-outs, sign-out, and (added after the browser run) the "server answered or did not" report |
| `messages.test.mjs` | 8 | a plain-English text for every error code the backend and the engine can send (compared with the real code lists) |
| `security.test.mjs` | 10 | the code with comments removed: no `innerHTML`, no `eval`, no `localStorage`, no inline script or style, no secrets-like strings, the content policy (`img-src 'self'` only, `connect-src` only the backend) |
| `structure.test.mjs` | 6 | page structure: unique ids, every control labelled, headings, sign-out clears **every** login and register field |
| `contrast.test.mjs` | 41 | WCAG AA contrast of the colour pairs, computed from the custom properties in `styles.css` |

**The first run was not all green (honest history).** 5 of the first 99 failed, none in the running page: (1) `--line-strong` had a contrast of 2.54:1 (needs 3:1 for a control border), so the colour was darkened; (2) the security test also scanned code **comments**, which mention the forbidden words, so it now strips comments first; (3) the content policy still allowed `data:` images, which nothing needed, so `img-src 'self' data:` became `img-src 'self'`. After that 99 passed. The 100th and 101st tests were added after the browser run found real bugs (9c).

**No mutation check was done on the web tests** (nobody broke the code on purpose to see whether a test fails). Treat the tests as a net with unknown holes.

### 9b. Browser run against a real local stack

One script (kept outside the repository) started a throw-away PostgreSQL 16 container, the **real engine** (uvicorn), the **real backend jar** and the web screen's own small static server, all with random secrets that were never printed; it stopped and removed everything afterwards (ports free, container gone). Checked in the browser pane:

- The page loads; the status light turns "Server ready"; headers and the content policy are as in `vercel.json`; the console has no errors.
- Empty sign-up form gives four plain messages. A real sign-up works. A wrong password says "e-mail address or the password is not correct" with the request id (it never says which).
- Consents switch on one at a time; the steps unlock in order; **withdrawing a consent locks "Analyse" again** and switching it back restores it.
- Demo data: 1,065 `SIMULATED` summaries stored in two batches. The three demo scenarios gave **55 Moderate** ("somewhat above usual"), **96 High** ("far above") and **20 Low** ("usual") on three different made-up people, each with a per-signal explanation, a trend with a one-day guess, ideas and the disclaimer. This shows the path works and the answers move in the expected direction on made-up data; it says **nothing** about accuracy on people.
- Too little recent data (the demo's last 15 minutes had passed): "Not enough data yet. No number was made and nothing was saved", the saved count did not change.
- Saved results: list, open one (shows only what was saved, with a note), "Delete all" with a confirmation box (works under the content policy; "Keep them" closes it and returns the focus).
- Reload restores the session; sign-out clears the tokens and **every** form field; focus goes to the main area.
- Keyboard: visible focus ring, a working "skip to main content" link.
- In-page audit of the finished page: no control without a name, no duplicate id, one `h1`, live regions present, `lang` set.
- Requests went only to the page's own address and the backend's (the last 200 of 404 in the log were checked).
- Backend answers to a browser permission check: from the allowed address 200 with the right headers; from a stranger's address 403, also for a plain GET.
- Sizes: 1280, 390 and 320 px wide (signed out, signed in with a result, sign-up with errors).

### 9c. What the browser run found (all fixed, all after the unit tests were green)

| Found | Fix |
|---|---|
| At 390 px the page scrolled sideways (width 527 px): single-column grids used `1fr`, which refuses to shrink below the content | every one-column grid uses `minmax(0, 1fr)`; checked again at 390 and 320 px |
| After sign-out the **create-account form still held the previous person's name and e-mail** | sign-out now clears every login and register field; a unit test was added |
| The trend chart's labels were cramped and oversized | redrawn with labelled 66 and 33 lines, short date ticks and a key sentence |
| The saved-results table lost its "View" button on a phone | cards on screens up to 520 px, table roles kept |
| A three-row sticky header filled a phone screen | not sticky on a phone |
| Footer links were 20 px tall (too small to hit) | padded |
| With the **backend stopped**, an analysis showed the right message, but the light at the top still said "Server ready" | the client now reports "answered or not" after every call and the light follows it; a unit test was added; the light no longer rewrites identical text (a screen reader would repeat it) |
| With the backend stopped, a reload gave a signed-out page with **no word about why** (a second sign-out call wiped the message) | the page says "Your session could not be restored" and keeps the stored session; after a real 401 it says "Your session has ended" |

Cosmetic, not fixed: a sign-out request shows as `ERR_ABORTED` in the network log although the server answered 204 (the old refresh token was then refused with 401, so sign-out did work). The browser's own console line for a wrong password (a 401) is expected.

### 9d. Failure paths

- **Engine stopped:** Analyse shows "The analysis service cannot be reached or did not answer in time. Nothing was stored." with the request id; no number appears; the saved count stays the same.
- **Backend stopped:** Analyse shows "The server cannot be reached", the light turns red "Server not reachable right now"; a reload keeps the session and says why.
- **Backend replaced by an empty one** (new database): the old tokens are refused and the page says "Your session has ended. Please sign in again."; the stored tokens are removed.

### 9e. The live copies (run 2026-12-27)

`https://stressguard-web-woad.vercel.app` and the backend `https://stressguard-api.vercel.app`, after both were deployed (`DEPLOYMENT.md` section 9):

- Page and files: 200; all security headers present; `test/`, `package.json`, `README.md`, `scripts/` and `.vercelignore` answer 404.
- CORS: preflight from the web address 200 (allow-origin = that address, allowed headers `authorization, content-type`, exposed `X-Request-Id, Retry-After`); from `https://evil.example` 403.
- One made-up person through the real page: sign-up took 2.3 s, demo data 6.8 s, analysis 2.9 s, result **47 Moderate**, basis `SIMULATED`, five signals, one saved result. (The number differs from the local run because every demo person is made from a fresh random seed.) Reload restored the session; sign-out cleared everything; sign-in again worked; the saved result opened; **"Delete all" worked across the two addresses** ("Deleted 1 saved result."). The console stayed empty. The page's resource list shows **two** addresses only (the page's own and the backend's). Checked at a phone width (390 px) in the browser pane.
- Cold start: the backend health check after the redeploy took 13.2 s (once).

### 9f. NOT tested (do not assume it works)

- **Other browsers** (Firefox, Safari, an older Chrome), **real phones and touch**, **a screen reader**, zoom of 200 % or larger text, high-contrast mode. Only one Chromium-based pane was used, and the "phone" was the same pane at 390 px.
- **Any automated accessibility or speed tool** (axe, Lighthouse): they need a download that was not approved. The in-page audit above is a short script of mine, not a full audit; the contrast test covers the colour pairs, not text over images or states.
- **Waiting for time:** the 15-minute access-token expiry was not waited out; renewal is covered by unit tests with a fake network and by the reload (which renews). A very slow or flaky network was not simulated.
- **More than one page of saved results** (the list shows 5 a page; the browser checks never saved more than 5), **many accounts**, and **two tabs at once**.
- **An attack on the page:** nobody tried to inject script or HTML into the running page, and no scanner was run (limit 43 in `SECURITY.md`).
- **The engine stopped on the live copies** (done only on the local stack).
- **Load:** none. The static files are served by Vercel; nobody measured anything.
- **Wrong device clock or time zone:** the page only shows a hint (demo data is stamped with the device's clock); not tested with a wrong clock.
- **Code coverage** was not measured.

### 9g. The installable app (run 2026-12-27, after the commit `4fd7394`)

Request: "show this in the Android app too". The earlier Android app was the first demo's installable web page (no separate package), so the same was done here: a manifest, PNG icons, a small service worker, an "Install app" button, and two changes to the content policy.

**Unit tests: 115, all passing** (14 new in `test/pwa.test.mjs`): the manifest (fields, colours equal to the page's, a "test copy" name, icons that exist as real PNG files of the size they claim, both "any" and "maskable"); the page's links; the content policy (`manifest-src`, `worker-src`, and the worker file's own policy); the **service worker run in a small fake of its environment** (it answers only GET requests for the page's own files, leaves the backend alone, is network first, never stores an error or a redirect, removes only its own old caches, stores every file the page needs); the install script; and the local server's real headers (a test starts the server and asks it).

**Mutation check of the new parts: 8 breaks, 8 caught** (the worker also handles other addresses; also answers POST; stores redirected answers; stores error answers; forgets a file; the manifest source is not allowed; a wrong icon size; the install script fetches something). Each file was put back and its SHA-1 compared. A later check put the header bug below back and the new test failed, as it should. (The first run of this check read nothing and reported "0 of 8"; the reading code was wrong, not the tests, and it was fixed and run again.)

**Real browser: headless Edge** (the same engine as Chrome), driven over the DevTools protocol from a throw-away profile, against the local server and then the live address:

| Check | Local | Live (HTTPS) |
|---|---|---|
| Page counts as installable (`getInstallabilityErrors`) | none | none |
| Manifest parsed, 3 icons | yes | yes |
| Browser's install offer reaches the page (the button's trigger) | yes | yes |
| Service worker registered, active, controls the page | yes | yes |
| Files stored | 13 of 13 | 13 of 13 |
| Console errors | only the expected CORS refusal (the live backend allows only the live site) | none |
| **Start with the server stopped** (reload after the worker is active) | page, style and script run; light says "Server not reachable right now" | not repeated live |

A deep link to another page while offline shows the browser's own error page (by design: only the page's own files are stored).

**What the checks found (all fixed):**

- **The worker did not install**, silently: the cache was created but stayed empty and the registration disappeared. Cause: my own policy. The worker's file is served with the page's policy, whose `connect-src` allows only the backend, so the worker's downloads of its own files were blocked. Fix: `sw.js` gets its own rule with `connect-src 'self'` and nothing else; the page keeps its strict policy (`SECURITY.md` item 50).
- **The local test server lost every security header** after I made it apply per-file rules: my code escaped every dot in the rule `/(.*)`, so that rule matched only dots. Found by reading the headers it sent; fixed; the new test starts the server and checks them (and fails with the bug put back).
- My fake of the worker's environment did not run the install step the first time, and it stored full addresses where my test expected short ones: test mistakes, no defect in the worker.
- Chrome warned on every load about the old `interest-cohort` entry in `Permissions-Policy`; removed.
- A first design stored `index.html`; the host redirects that name, and a redirected page cannot be shown from a worker, so the start page is stored as `./` and a test forbids the other.

**NOT tested (do not assume it works):**

- **A real phone.** No phone was connected to this PC during this work. Chrome's own "Install app" step on Android, the icon on the real home screen (the round cut of the maskable icon), the full-screen window, and the result of opening it were **not seen on a phone**. Edge's report that the page is installable is strong evidence for Chrome, not a replacement for trying it.
- **An iPhone** (Safari, "Add to Home Screen"): not tested; the install button does not appear there.
- **The built-in browser pane of the desktop app cannot register service workers at all** ("An unknown error occurred when fetching the script"), so every worker check above used Edge instead.
- **A new version reaching an already installed copy.** Network first is unit-tested with a fake; nobody installed one version, deployed the next and watched the phone pick it up.
- **Several tabs or windows at once**, a full disk (the browser may refuse to store the files), clearing the browser's data while the app is installed.
- **Any attack on the worker** (limit 50 in `SECURITY.md`).
- Still true from 9f: other browsers, screen readers, scanners, load.

### 9h. Real readings from a Bluetooth heart-rate band (run 2026-12-27, after the commit `4e68aab`)

Request: "I want to see real data". The page can now read a person's own standard Bluetooth heart-rate band and store one `MEASURED` summary per finished minute (`web/README.md`, "Use your own band"). **No real band was available. Everything below used a fake band that the test itself builds.**

**Unit tests: 168, all passing** (53 new). `test/band.test.mjs` (34): the heart-rate message (8-bit and 16-bit values, beat gaps in 1/1024 s, the skin-contact bits, the energy field that moves the gaps, short and empty messages); variability (a clean minute, a few bad gaps left out, too few or too dirty gaps give no number, the 20 % rule on its own, the plausibility cap); the minute record (exact fields; **no breathing, temperature, conductance or steps**; quality is the share of the minute with readings; thin minutes skipped; numbers follow the backend's decimals); the clock-minute windows; the send queue (sent once, offline then later in order, 4-hour cap, a refused batch dropped, three refusals stop it, missing consent stops it at once, 401/429/503 keep the minutes, duplicates counted, stopping throws away the running minute); and source rules (no write call to the band, no `getDevices`, no network or storage in these files). `test/ble.test.mjs` (19): the connection run against a fake band and a fake screen lock (only the standard service is requested, readings arrive parsed, drops are retried 2/4/8/15 s and give up after 12, stopping releases band and screen and cancels waiting retries, a late drop message after stopping starts nothing, the screen lock is taken again when the page returns, the band's name and address never leave the module, error texts).

**Break-it-on-purpose check: 16 changes to the new code, 16 caught** (skin contact not checked; heart-rate range removed; thin minutes accepted; the 20 % rule removed; a made-up steps value added; wrong label; missing consent no longer stops; the running minute kept at stop; queue never limited; no stop after repeated refusals; never gives up reconnecting; any device accepted; screen lock not released; reconnect after the person stopped; Bluetooth blocked by the header; a file missing from the offline list). **The first run caught 14.** The two misses were weak tests, not code: the 20 % rule was hidden by the separate 250 ms cap, and the "late drop" guard was unreachable through the normal path. Both tests were tightened and the check was run again (16 of 16). The check ran in a throw-away copy while a browser run used the real files.

**Real-clock browser run: 27 of 27 checks** (headless Edge at 390 px width against the real backend jar, the real Python engine and a throw-away PostgreSQL, all on this PC; the fake band is injected as `navigator.bluetooth` and sends one message a second with realistic beat gaps). Scenario on the clock: connect on a minute boundary; the band drops for about 7 s in minute 1 and the page reconnects by itself; skin contact is lost for 45 s in minute 2; minutes 3 and 4 are clean; stop 12 s into minute 5.

| Check | Result |
|---|---|
| Connect button locked until the first consent, and until the "cannot be deleted yet" tick | yes |
| The page asks the browser for the standard heart-rate service only | yes |
| A `BLE_HEART_RATE_BAND` device named "My heart-rate band" is created (the fake band's own name is not stored) | yes |
| Dropped band shows the reconnect text, comes back by itself (3 connect attempts in all) | yes |
| No skin contact shows "no reading with skin contact" | yes |
| Stored / skipped | **4 stored, 1 skipped** (the contact-loss minute), nothing waiting |
| What the server holds (read back by the API) | exactly 4 records, labelled `MEASURED`; only heart rate, variability and quality filled; heart rates 63 to 66, variability 29 to 33 ms; quality 1, 1, 0.88 (the minute with the drop), 0.95 |
| Analysis on "Real readings" with a made-up 5-day fixture as the personal baseline | a wellness index was produced and labelled `MEASURED` (see the note) |
| Browser errors or warnings | none |
| No Bluetooth in the browser | the page says so and has no connect button |
| Signing out while connected | the band is stopped and no more readings are taken in |

*Note on the analysis:* a person's personal baseline needs at least 100 resting minutes with values on at least 3 days (`BASELINE_NOT_READY` otherwise), and a real session cannot produce that in minutes. For the run, 5 earlier days (750 minutes of made-up heart rate and variability) were stored through the API **in the throw-away local database only**, labelled `MEASURED` on the same band device, so the whole path could be seen once. **That fixture is not real data and its index number means nothing.** It was never put on the live copy. In an earlier run of the same test, the throttled fake band delivered only one usable minute (see the last list below); the analysis answered "not enough data" (1 usable record, 3 needed) and made no number, as it should.

**What the checks found (all fixed):**

- **The band would never have reconnected in a real browser.** The reconnect timer was stored on the connection object and called as its method; the browser refuses that ("Illegal invocation"). Node accepts it, so all unit tests passed. Found by the browser run (the page stayed in "reconnecting" for ever). Fix: the timer is called on its own. The test timers now throw like the browser's; the new test fails 4 tests with the old code.
- **Texts that now told the opposite**: the banner said "please use made-up data only", the intro and the footer said a real wearable cannot be connected, the sign-up tick box said "I will not enter real health data", and the consent details said demo summaries cannot be deleted (real ones cannot either). Found by looking at the screenshot of the finished page. All four were rewritten, and a tick box was added to the band step because **real readings cannot be deleted** (`SECURITY.md` item 51).
- Test-setup problems (no defect in the page): the headless browser throttled the fake band's own timer to one message a minute after about 40 s (the page was treated as hidden; fixed with the browser's no-throttling switches, the page itself was fine); one check ran before the page had made the device record; a hidden file was missing from the throw-away copy.

**NOT tested (do not assume it works):**

- **A real band, and any make of band.** The fake sends what the standard allows in the way I chose (one beat gap per beat, a message a second). Real bands differ: some send no beat gaps (the page then stores heart rate without variability, by design; only a unit test covers this, the browser run's fake always sends gaps), some send several gaps in one message or resend old ones, some report contact bits differently, some stop sending when the phone sleeps.
- **A real phone**: Chrome's own Bluetooth chooser, the Android permission for nearby devices, what the screen lock really does, what happens when Chrome is sent to the background or the phone sleeps (the page says to keep it in front; the page cannot collect otherwise), battery use.
- **Long sessions and several days.** The longest run was about 5 minutes. Hours of collecting, the 4-hour offline queue and days of use were not run. So the engine's rule (at least 100 minutes on 3 days) has never been met by anything but a made-up fixture.
- **The live copy with a band.** The deploy was checked for files, headers and the page; nobody connected a band to it and no data was stored on it by these tests.
- **Heart-rate variability quality against a reference.** RMSSD from one-minute windows is a short-term estimate; it was not compared with a medical recorder. Its clean-up rules are my choices (`web/README.md`).
- **Movement.** A band sends no steps, so movement cannot be seen by the engine (`SECURITY.md` item 53). Not tested with a person who moves.
- Other browsers: Web Bluetooth does not exist in Safari or Firefox (the page says so; tested by removing it from the test browser).


## 10. Phase 1: data rights and safety net (run 2026-12-27, after the commit `c0c7553`; nothing of this is pushed or deployed)

**Final runs after the last change to any file:**

```
backend   mvn -o -B verify      Tests run: 284, Failures: 0, Errors: 0, Skipped: 0   BUILD SUCCESS   (real PostgreSQL 16 in Docker)
web       node --test "test/*.test.mjs"   183 passed, 0 failed
engine    python -m pytest      70 passed
```

Before Phase 1: backend 256, web 168. **28 new backend tests:** `AccountDataTest` 15, `StrictOwnerErasureTest` 1, `ClientAddressFilterTest` 6, `ProtectionSettingsTest` 5, `ArchitectureTest` +1 (the `account` module may know only shared, audit and auth). Existing tests changed: `RbacTest` (+2 endpoint rows), `TenantIsolationTest` (+2 own-data endpoints), `ApiContractTest` (47 endpoints), `MigrationTest` (eight migrations, `V8`), `ConfigDefaultsTest` (+3 defaults), `IntegrationTest` (limits raised so the old tests are not slowed down). **15 new web tests** in `web/test/account.test.mjs`.

**What the backend tests prove (each one runs against the real database):**

- Erasure removes everything of **one** person (readings, daily summaries, results, devices, consents, sessions, the person) and nothing of the other person in the same company; the e-mail address is free again; a second call answers 401.
- A wrong password erases nothing, answers 400 and counts towards the 5-failure lock (then 429). The word `DELETE` is required.
- The Super Admin and the only administrator of a company with other people are refused with 409 (`PLATFORM_OPERATOR`, `LAST_ADMIN`); after the other person leaves, the administrator can go.
- The application role still cannot `DELETE` from `users` directly; the function refuses another caller (SQLSTATE `42501`); the consent log still cannot be changed or deleted outside an erasure.
- `StrictOwnerErasureTest`: the same erasure works on a **fresh database whose owner is an ordinary role bound by row-level security** (like a managed host such as Neon). This test exists because the main test database has a superuser owner, which ignores row-level security and could hide a broken policy.
- The audit entry of an erasure holds counts only. The export holds the person's own rows, no password hash, and is itself audited.
- Per-person limits (300 a minute; 6 downloads or erasures per 10 minutes), the client address behind a proxy (only with `trusted-proxy-hops`), the API description switched off (401 without a token, 404 with one, health stays 200), and the file-name header readable by the web page (CORS).

**Browser run, 32 of 32 checks** (headless Edge at desktop width, against the real jar, the real Python engine and a throw-away PostgreSQL 16 on this PC; made-up person, `SIMULATED` data only; script `account_e2e.mjs` in the working folder, not in the repository): sign-up, consents, 1,065 demo summaries, one saved result, "Download my data" (the browser really saved a file named `stressguard-my-data-2026-12-27.json`, 1,065 readings, no password hash, every reading `SIMULATED`), "Delete my account" (lower-case word refused on the page; wrong password refused and the typed password wiped; right password erases), then the database was queried: **zero rows of the person left** in users, readings, results, devices, consents and sessions; the audit log kept its rows and holds no e-mail address; the old password and the old token no longer work; the company was renamed `Erased account`; the browser reported no script error, no policy violation, no failed file.

**What this run found (all fixed before the final run):**

- The download worked, but the browser saved it as `stressguard-my-data.json`: the file name header was not readable across origins. `Content-Disposition` is now in the CORS exposed headers (one new test). Neither the backend tests nor the web unit tests could see this; only the browser run did.
- After an erasure the success message was written into the sign-in form while the sign-up form was on show, so the person could not see it. The page now switches to the sign-in form first (one new unit test, and the browser run checks that the message is visible).
- Earlier in the build: the first two `AccountDataTest` failures were test set-up (daily summaries exist only after the retention job); `MigrationTest` and `TenantIsolationTest` correctly failed until they knew about the new migration and endpoints.

**NOT tested or NOT done (do not assume it works):**

- **CI: first run 3 of 4 green; second run (after the command fix) all 4 green** (see 10b). That is two runs on one branch on GitHub's machines, not a long record; Java and web packages are still not scanned for known vulnerabilities.
- **No break-it-on-purpose (mutation) check was done for Phase 1**, unlike sections 7c, 8c and 9h. The tests were not shown to turn red when the protections are removed, apart from the ones that failed on their own while the code was built.
- **Deployment (done 2026-12-27, see 10b).** The live backend and page now run the Phase 1 code (the engine was not changed, so it was not redeployed). `V8` ran on the live Neon database as part of the start-up (the application only starts when all migrations apply, and the live API now lists the new endpoints), and an erasure and a download were then run on the live copy with a made-up person (10c).
- **Behind Vercel.** The number of proxies for `STRESSGUARD_TRUSTED_PROXY_HOPS` on Vercel was not verified, so the setting is off by default.
- **Load.** The limits were tested with tiny numbers (2 and 10 calls), not under load. A big export (hundreds of thousands of rows) was not run; the file is streamed in chunks but its memory use and time were not measured.
- **Two instances at once:** counters are per instance.
- **Browsers:** only headless Edge. No phone, no Firefox or Safari download behaviour.
- **No lawyer has looked at** what stays in the security log, or at deleting the consent rows with the person.
- **The `pip-audit` step** was never run on this PC (it needs a download that was not approved); it ran in CI (10b). Java and web packages have no vulnerability scan.

### 10b. The push, the first CI run and the live deployment (2026-12-27)

**Push.** Commit `4456349` (47 files) went to the public repository after the GitHub login was given the `workflow` permission by the owner (the first push was refused without it).

**First CI run (GitHub Actions, run 52080150275, on GitHub's own Ubuntu machines):**

| Job | Result |
|---|---|
| Secret scan | passed |
| AI engine (Python 3.12) | passed; the package audit (`pip-audit`) printed "No known vulnerabilities found" (first time it ran) |
| Backend (Java 21, real PostgreSQL in Docker) | **passed: 284 tests, 0 failures, 0 errors, 0 skipped, 1 min 29 s** |
| Web screen (Node 24) | **FAILED before running a single test**: `node --test test/` made Node 24 look for a module named `test`; it does not accept a folder name there (Node on this PC, version 26, does). This is a mistake in the command, not a failing test |

Fix: `node --test "test/*.test.mjs"` in `ci.yml`, `web/package.json`, the READMEs (commit `664b519`). **Second CI run (id 52081354555): all four jobs green** - secret scan, AI engine, backend (284 tests, 0 failures) and web screen (**183 of 183 on Node 24.24.0**, 0 failed, 0 skipped). So the failure was the command, as suspected.

**Open side effect:** three Dependabot pull requests (engine packages `fastapi`, `uvicorn`, `starlette`; numbers 1 to 3) were opened from the old commit. Their web job still shows red because their branch has the old command, not because of their change. They were **not** merged or rebased, and the engine tests were not run with those versions.

**Live deployment (by hand with the Vercel CLI):** backend deployment `stressguard-4q3j15epm`, web deployment `stressguard-fxc0jtqib`. The engine was not changed and was not redeployed.

Checked on the live copies afterwards (no account was created):

- Backend health UP. The first call after a pause answered **503 once** (start-up of the sleeping function, about 13 s), the next calls 200 in under a second. Seen twice today; the web page's "waking up" hint covers it but this was not tested on the page.
- The API description lists **47 operations** (was 45), including `/api/v1/me/export` and `/api/v1/me/erasure`; both answer 401 without a token; a wrong login answers 401 without a stack trace.
- CORS: the preflight for the download endpoint is allowed for the web page's address and answers 403 for another address.
- Web: all files answer 200; seven files compared by checksum are **identical to the local files**; the new texts are there and the old "cannot be deleted" text is gone; one `Content-Security-Policy` header, the same headers as before; in headless Edge the page is installable with no installability errors, the service worker controls it and stores the files, and the status light says "Server ready" (the live page really reached the live backend).

**Not checked at this point:** a real download and a real erasure (done afterwards, see 10c); the cold-start 503 on the page itself (still not tested on the page).

**Left as it was:** the public API description (Swagger) is still public (the setting was not changed); the three made-up demo people are still in the live database.

### 10c. Live check of "Download my data" and "Delete my account" (2026-12-27, with the owner's yes)

**What was done.** A script drove headless Edge against the two live addresses only (the page and the API; it refuses any other address). It created **one made-up person** (e-mail ending in `@example.test`, a random password kept only in memory and in a private scratch file that was deleted after the erasure), gave the two consents, stored **SIMULATED** demo data, ran one analysis, downloaded the data, tried a wrong password, then erased the person through the page. No database access was used; everything went through the public page and API.

**Result: 26 of 26 checks passed.**

| Step | Result |
|---|---|
| Sign up on the live page, status light | passed (live page reached the live backend) |
| Demo data | 1065 summaries stored, all labelled SIMULATED |
| One analysis | saved (live engine reached) |
| Download | the browser saved `stressguard-my-data-2026-12-27.json` (the server's own file name was readable, so the CORS fix works live); the file held the person's own account, **exactly 1065 readings, all SIMULATED**, 1 result, 1 device; **no password hash** in the file |
| Wrong password on erase | refused in plain words; password field wiped; person still signed in; account still there (the API still answered 200) |
| Erase | the page showed "Your account was erased" and the message was visible; it listed **1065 readings, 1 saved result, 1 device, 2 consent entries, 1 sign-in session** removed, and said the security log stays and that backups are not covered |
| After the erasure | the old e-mail and password answer 401; the old access token answers 401; the tab holds no session |
| Browser console | no script errors, no policy violations, no failed files (0 cold-start 503 answers this time, the backend was awake) |

**What this proves:** on the live copy, `V8` and `erase_person` work on Neon for a real person's rows, the download is complete and honest, a wrong password erases nothing, and the page tells the truth about what is and is not removed.

**What it does not prove (do not over-read it):**

- The database was **not read directly**: that the audit rows stayed and that the person's organisation was renamed `Erased account` is shown by the tests on PostgreSQL in Docker (10) and by the function's own report, **not** by a look into the live Neon database.
- One person, one browser (Edge, headless, on this PC). Not a real phone, not Chrome, not other people at the same time.
- The data was SIMULATED. A real band's readings were not used, so the erasure of `MEASURED` rows on the live copy is shown only by the local tests.
- It leaves on the live copy: its audit rows (append-only, no health values, no e-mail) and one organisation row named `Erased account` (suspended). This is by design and is the first such leftover on the live database.
- The cold-start 503 on the page itself, and the three older made-up demo people, were not tested or touched.

## 11. Design system and two themes (run 2026-12-27; committed and pushed afterwards, deployed live the same day)

Phases U0 and U1 of `documentation/audit/UX_ROADMAP.md`, built after the fifth master prompt (new palette, dark first, light theme, design system). The backend, the engine and the API were not touched.

### 11a. Unit tests: 265 pass, 0 fail (`cd web; node --test "test/*.test.mjs"`)

| File | Tests | What it checks |
|---|--:|---|
| `contrast.test.mjs` | 111 | read from `styles.css`: 33 text pairs (4.5:1) and 19 shape pairs (3:1) in **each** theme, the dark palette is exactly the asked-for hex values, both themes define the same tokens, the two light copies (device-chosen and button-chosen) are identical, `color-scheme` per theme, **no colour literal outside the three token blocks**, spacing is a 4 px scale |
| `theme.test.mjs` | 11 | the stored word is read safely (anything but `dark` or `light` means Auto, blocked storage too), only `dark` or `light` is ever written and Auto removes the key, the button cycles Auto, Dark, Light, the page and both browser-bar colour tags follow, the bar colours equal the style sheet's page colours, the button's spoken name contains its visible word, the live region speaks only after a press, the page has the button and the skeleton is used |
| `security.test.mjs` | 11 (was 10) | `localStorage` is still banned in every file except the two theme files, which may use only the key `sg-theme`, write only `dark` or `light`, and the early script only reads; its tag sits in the head before the style sheet |
| `structure.test.mjs`, `pwa.test.mjs` | 6, 14 | changed for the new viewport text, the two theme-colour tags, the 17-file cache `stressguard-shell-v3` and the cleanup of `v0` and `v2` |

**Break-it check, 7 of 7 caught** (copies of the files were restored after each break and compared byte for byte): light secondary text too pale in one light copy (6 failures), white text on the bright dark-theme button (3), a hex colour written into a component (1), another file using `localStorage` (2), the theme file storing a second key (1), the early script removed from the page head (1), a token missing from the light theme (7). This is a small set; other kinds of break were not tried.

### 11b. Browser run against the real local stack (headless Edge, one browser, made-up person on a throw-away database)

Script kept outside the repository. **25 of 25 checks passed** on the final run (the first run found 4 failures, all the same thing: expander headings drawn 32 px high instead of 44 px; fixed in `styles.css`, then 25 of 25). What it checks, in **both themes at 320, 360, 390, 768, 1024 and 1440 px** for each state (start page, create-account form with an error, signed in with nothing done, result with saved results and account card, confirmation dialog open, loading state with the placeholder): the right page colour and `color-scheme`, the **drawn contrast of every visible text** (computed from the real colours in the browser, text 4.5:1 or 3:1 for large), every button, summary and field at least 44 px high, no sideways scroll. Also: Auto follows the device in both directions; the button cycles with the right label, name, stored word and page; a manual choice beats the device; **after a reload the chosen theme is already on the page before the first picture** (no flash); nothing but `sg-theme` is ever in `localStorage`; no font file is loaded; reduced motion stops the shimmer and spinner and normal motion starts them; the keyboard focus ring is 3 px in both themes; and no script error, policy violation or failed file was reported. The old flow was driven through it: sign up, two consents, made-up data, analysis, saved result, delete dialog (cancelled).

Screenshots of the start page, the signed-in page, the result and the dialog were looked at by me (dark 1440, light 390): one flaw was found and fixed (on phones the theme icon sat alone on its own row; the header is now two tidy rows, checked again at 390 and 360).

### 11c. Older checks re-run on the new design

- `account_e2e` (download and erase, local): **32 of 32**.
- Installability check (`pwa_check`): no installability errors, worker controls the page, cache `stressguard-shell-v3` holds the new files, no manifest errors.
- `band_e2e` (fake band, real clock): **27 of 27** with a **fake** band against the local jar, engine and throw-away database (no real band). One check failed on the first re-run because it looked for the words "cannot be deleted", which Phase 1 had already removed from the page (they are not in the pushed version `1d2a30d`); the check now looks for the current words. No application change was needed. The run takes about 7 minutes because it follows real clock minutes.

### 11d. NOT tested (do not assume)

- A real phone, a tablet, an iPhone, a foldable. Only one headless Edge and the browser's size emulation were used.
- A screen reader, voice control or a keyboard-only walk through every screen. Only the focus ring and the live region were checked.
- Lighthouse and axe (both would be downloads; they need a yes). Gradients and images are not measured by the drawn-contrast script.
- The live copy: it still has the old design. Nothing was deployed.
- Colour-blind simulations. Status is shown by words and shapes as well as colour, but this was not simulated.

### 11e. Deployed and checked live (2026-12-27, after the owner's yes; web project only)

Deployment `stressguard-g3v1gru4e` at the usual address. Checks run against the live address: **17 of 17 files byte-identical** to the local ones (sha256); one `Content-Security-Policy` header with `connect-src` the backend only; `Permissions-Policy` with `bluetooth=(self)` and camera and microphone off; `/sw.js` has its own policy; cache name `stressguard-shell-v3`; the installability check finds no errors and the worker controls the page; **8 of 8** browser checks in headless Edge on the **signed-out** pages only (Auto follows the device, the button cycles and stores only the word, the chosen theme is there before the first picture, contrast of every drawn text, 44 px controls, no sideways scroll at six widths in both themes, no console errors). **Not done on the live copy:** the signed-in screens (they need a made-up account there, which needs its own yes); the backend was not redeployed and was not changed.

### 11f. GitHub CI on the pushed commit `917ddfd`: backend job failed once, a weak test (found, fixed locally)

Run 52090702752: engine, secret scan and web jobs passed (the web job ran 265 tests on Node 24); the **backend job failed: 283 of 284**, `TokenAttackTest.aTamperedSignatureIsRefused` answered 200 instead of 401. Cause: the test helper changed only the last character of the signature. An HS256 signature is 32 bytes (256 bits) written as 43 base64url characters (258 bits), so the last character has 2 unused bits; if the original last character is A, B, C or D (1 in 16) the replacement leaves the decoded signature identical and the server correctly accepts what is, in effect, the same token. It passed in earlier runs by luck. No backend code changed in this push, and the test is about the app refusing forged tokens, which it does. **Fix (committed and pushed afterwards as `828b7d7`; its CI run 52091825924 passed all four jobs):** the helper changes the first character; new `TokenForgeTest` checks 2,000 random signatures. Proven both ways: with the old helper the new test fails (first at signature 1, a signature ending in `A`); with the new helper it passes. Full backend run: **285 tests, 0 failures** on a real PostgreSQL. One green run alone would prove little against a 1-in-16 flaw; the unit test is the real proof.

## 13. Home overview, phase U3 first part (run 2026-12-27; built and tested on this computer, then deployed live and pushed)

Ring, bars and five signal cards at the top of Home (`web/js/dash.js`, maths in `web/js/format.js`). The backend, the engine and the API were not touched.

### 13a. Unit tests: 309 pass, 0 fail (`cd web; node --test "test/*.test.mjs"`)

| File | Tests | What it checks |
|---|--:|---|
| `dash.test.mjs` (new) | 11 | runs the card code in a tiny fake page: nothing stored gives one honest card and no picture; data of another kind is named, not mixed; a signal that was never stored draws no line and no number; a stored signal shows the newest value, the words for its picture, its basis and a comparison only when it can be made; a gap in the data is a gap in the line; the ring and bars carry the saved results as stored; bars need two results; every picture has `role="img"` and an `aria-label`; the 3-hour window and its fallback; the greeting |
| `format.test.mjs` | 18 (was 10) | ring share and clamping, series points (missing value skipped, zero kept, window), line geometry (gap broken, stays in the box, one point, flat series), the gap rule following the data's spacing, change (up, down, flat, too few), bars, `spanWords`, dates, greeting, signal list |
| `pwa.test.mjs`, `theme.test.mjs` | 14, 11 | 19-file cache `stressguard-shell-v5` (v4 is deleted at activation); five loading placeholders in `app.js` |

**Break-it check, 7 of 7 caught** (file restored after each break and the suite re-run clean): a missing value read as 0, gaps never broken, the line losing its `aria-label`, the ring drawing a fill with no result, bars from one result, the 3-hour window dropped, the "about the same" band removed. (A first version of the checking script misread the test output and reported every break as missed, so it was rewritten to use the exit code before the result was trusted.)

### 13b. Browser run against the real local stack (headless Edge, one browser, one made-up person on a throw-away database): 12 of 12

New person: one "Nothing to show yet" card, no pictures, link to Devices and data; the greeting names the person. After demo data (before any analysis): five signal cards, empty ring (a dash, no fill), no bars. The newest heart rate drawn equals the newest the server holds; the lowest and highest in the words of the heart-rate line equal those of the same 3-hour window read from the server. After one analysis the ring shows the same index as the big gauge and the newest saved result on the server (rounded). With two saved results the bars appear, one per result. Both themes at six widths (320 to 1440 px): contrast of every drawn text, 44 px controls, no sideways scroll. After "Delete all my saved results" the ring is empty again, the bars are gone, the signal cards stay. Signing out empties the overview and the greeting. No script error, policy violation or failed file. The installability check is clean with the 19-file cache.

Faults the run found (both fixed, then the run repeated): the greeting kept the last person's name in the hidden page after sign-out; the first chart drew 20 hours of empty time (see the changelog). Two failures of the first run were mistakes of the script, not of the page (the script compared with all 100 summaries while the card draws the newest 3 hours).

### 13c. NOT tested (do not assume)

- (Opened on the live copy afterwards, see 13e.)
- No real phone, no tablet, no iPhone, no screen reader; one headless Edge only.
- Real band readings on the cards (the run used the SIMULATED demo data; the MEASURED and USER_ENTERED paths are covered by the unit tests only).
- No Lighthouse or axe run (not downloaded).
- The look was compared with the owner's picture by eye only; it is a similar style (dark cards, ring, small charts), not a copy, and the picture's mood, sleep and voice screens have no data behind them.

### 13d. Deployed and checked live (2026-12-27, after the owner's "Push and go live"; web project only)

Deployment `stressguard-k4eit04rg` at the usual address. Checked against the live address: **19 of 19 files byte-identical** to the local ones (sha256); one CSP header with `connect-src` the backend only; `bluetooth=(self)` in the permissions policy; `/sw.js` has its own policy; worker cache `stressguard-shell-v5` includes `js/dash.js`; installability check clean (no installability or manifest errors, worker controls the page); signed-out pages in both themes at six widths **8 of 8** (contrast, 44 px controls, no sideways scroll, theme button and stored word). At that moment no account had been made on the live copy; the overview was opened there afterwards, see 13e.

### 13e. The overview opened on the live copy with one made-up person (2026-12-27, after the owner's "Yes, create it"): 10 of 10

One made-up person (e-mail ending in `@example.test`, random password kept only in memory and a private scratch file, never printed), SIMULATED demo data only, limited to the two live addresses. A new person sees one "Nothing to show yet" card and a greeting with the name; after demo data the five signal cards with their lines, an empty ring, no bars; the newest heart rate drawn equals the newest one the live server holds; after one analysis the ring shows the same index as the big gauge and the newest saved result on the server; after a second analysis two bars; both themes at six widths (contrast, 44 px controls, no sideways scroll); then the person was **erased from the Account screen** (the overview and greeting emptied, the live server answered 401 to the old login). No script error or policy violation; only the two live addresses were contacted. Screenshots were looked at. Live leftovers: audit rows and one "Erased account" organisation (the log is kept on purpose). Not proven: real band values, real phone, tablet, iPhone, screen reader.

The same run **measured the drawn text sizes** on all four screens at 390 and 1440 px (every visible text, SVG text scaled by its picture): smallest 10.5 px on the phone (bar numbers and dates), 11.3 px (trend axis labels), 12 px (scale labels under the difference bars, badges, chips), 13 px (card captions, menu labels, table headings), 16 px body. That is why 13f was done.

### 13f. Text size pass (built and tested on this computer, then deployed live and pushed)

`web/test/typography.test.mjs` (4 tests) reads `styles.css`: nothing below 12 px, only `.badge` and `.chip` as small as 12 px, captions and table headings 14 px, chart text 13 units or more, the page keeps the base size. Break-it 3 of 3 caught. Browser run on the local stack, now **16 of 16** (the 12 earlier checks plus the drawn text size on all four screens at 320, 390 and 1440 px): the smallest drawn text is **12 px** (badges and chips) everywhere, and everything under 14 px is a badge, chip, scale or chart label or menu label. 313 of 313 web tests pass. Not done: real phone, the system font size setting of a phone, screen reader.

**Deployed and checked live (2026-12-27, after the owner's "Push and go live"; web project only):** deployment `stressguard-4c2zrwy7r`. **19 of 19 files byte-identical** to the local ones (sha256), one CSP header with `connect-src` the backend only, `bluetooth=(self)`, worker cache `stressguard-shell-v5`, installability clean, signed-out pages in both themes at six widths **8 of 8**. The drawn text size of the live sign-in page was measured at 320, 390 and 1440 px: smallest 12 px (one badge). The live `styles.css` was read and holds the new rules (bar numbers 13 units, captions 0.875rem, trend axis 14 units, gauge caption 13 units, bars chart at most 20 rem). **At that moment** no account had been made on the live copy for this step; the signed-in screens were measured live afterwards, see 13g.

### 13g. Signed-in screens measured on the live copy after the text-size deploy (2026-12-27, after the owner's second "Yes, create it"): 13 of 13

One made-up person (e-mail ending in `@example.test`, random password kept only in memory and a private scratch file, never printed), SIMULATED demo data only, limited to the two live addresses. The earlier overview checks repeated live (new person card, five signal cards with lines, newest heart rate equals the server, ring equals the big gauge and the newest saved result, two bars after two analyses, both themes at six widths) and the **drawn text size of every visible text on Home, Devices and data, History and Privacy and account at 320, 390 and 1440 px**: smallest **12 px** (badges and chips) on every screen; the only other texts under 14 px are the scale labels under the difference bars and the menu labels (13 px) and chart labels (12.3 px at 320 px, 13 px or more at wider screens). Then the person was **erased from the Account screen** (overview and greeting emptied, the live server answered 401 to the old login, scratch file deleted). No script error or policy violation; only the two live addresses were contacted. Live leftovers: audit rows and one "Erased account" organisation (the log is kept on purpose). Not proven: real band values, a real phone, the phone's own font-size setting, a screen reader.

## 12. App shell and navigation, phase U2 (run 2026-12-27; built and tested on this computer, then deployed live and pushed)

Phase U2 of `documentation/audit/UX_ROADMAP.md`: four screens and a menu (decision UX-D2: only screens that work today). The backend, the engine and the API were not touched.

### 12a. Unit tests: 290 pass, 0 fail (`cd web; node --test "test/*.test.mjs"`)

| File | Tests | What it checks |
|---|--:|---|
| `nav.test.mjs` (new) | 21 | the menu lists exactly the four screens and each has a link, a screen and a heading in the page; every place the page code writes into exists on its screen; an address fragment is a route, an unknown route, or none of the router's business (`#main`, empty, odd input such as `#/__proto__`, script text); the router run against fakes of the page and the window: sign-in shows Home or the screen in the address, a link shows only that screen and moves the focus to its heading, back and forward, skip link leaves the screen alone, unknown goes Home, going from code pushes one entry and ignores repeats and bad names, signed-out ignores the address, sign-out hides everything and restores the title and clears the address; menu width words and modes; the page code switches the router on at sign-in and off in the one signed-out function, and opens a saved result on Home first; the splash is shown only in the stored-session branch and hidden in every outcome; no text says "step 1" or "step 2" any more; menu styles (60 px links, fixed bottom bar with the safe area, side menu from 720 px, current screen marked, page padding so the bar hides nothing); the result layout follows the card width and its rules come after the base rules |
| `security.test.mjs` | 11 | the page address is still not read anywhere except `js/nav.js`, which may read only the fragment (not the query string), and may not fetch, build HTML or import the backend client |
| `structure.test.mjs`, `pwa.test.mjs`, `theme.test.mjs`, `contrast.test.mjs` | 6, 14, 11, 115 (was 111) | changed for five headings, route links (`#/home`), the 18-file cache `stressguard-shell-v4` (activation removes `v0`, `v2`, `v3`), the fourth loading placeholder, two new shape pairs (current-screen marker, menu icons) |

**Break-it check, 12 of 12 caught** (files restored after each break and compared): a menu link removed, the skip link treated as an unknown route, `go()` pushing a duplicate entry, sign-out not switching the router off, "View" on History not going to Home, the router reading the query string, a place the page writes into lost, an old "step 2" text back, a menu link only 40 px high, the current-screen mark never removed, an unknown address not going Home, and the container rule removed. One slip of mine: my restore list missed one file after the "old text" break, I noticed it from the failing count and restored it by hand before going on.

### 12b. Browser run against the real local stack (headless Edge, one browser, made-up person on a throw-away database)

Script kept outside the repository. **40 of 40 checks passed** on four full runs, including the last two (after the script fix described below). What it checks: the signed-out page has no menu and no splash; sign-up lands on Home with address, title, one screen and the current link marked; the path shows the real status at each stage (To do / Locked, then Done); every menu link by click and Enter shows only its screen, sets address and title, moves the focus to the heading and scrolls to the top; the first Tab stop after the skip link is in the menu; the skip link does not change the screen; back and forward; an unknown address goes Home; the old flow screen by screen (consents on Account, demo data on Devices with the new link, analysis on Home, saved result listed on History, "View" opens it on Home and back returns, the delete dialog opens and closes); both themes on all four screens at six widths from 320 to 1440 px (contrast of every drawn text, 44 px controls, no sideways scroll); on a phone the menu is fixed at the bottom with links at least 44 px high and the last line of the page is above it; at tablet width a narrow side menu; a reload on `#/devices` stays on Devices and the splash was shown; the wide screen starts with the wide menu and the collapse button narrows and widens it; reduced motion switches the screen fade off; signing out hides the menu and screens and clears the address, signing in again starts at Home; no script error, policy violation or failed file.

**Findings of the browser run, all fixed or explained:**

1. The first run found a **real layout fault**: at 1024 px with the narrow side menu the result card was too narrow for the gauge beside the words and the page scrolled sideways by 22 px. Fixed by making the result layout follow the card width (container queries); a first version of that fix put the rules before the base rules, where they would have done nothing; caught by me before the run and guarded by a test.
2. Two spacing flaws seen in screenshots (download and delete boxes ran together on Account; path links indented) were fixed.
3. **Flaky check, a fault of the test script:** a contrast check failed in 4 of the 8 full runs that reached it, always the same three elements right after the theme change. The probe at the failing moment showed `visibilityState: hidden` and the page clock at 0: the headless tab was hidden after a reload, so no colour fade could finish. Not a page defect (the colours are correct once settled; a debug run with a visible tab showed no failure). The script now brings the tab to the front; the next two runs passed. I cannot say why the tab is sometimes hidden.
4. The older account script failed one check (focus in the erase form) because it clicked in a screen that was not showing; it now opens the Account screen first.

### 12c. Older checks re-run

- `account_e2e` (download and erase, local): **32 of 32** (after the script fix above).
- `band_e2e` (fake band, real clock): **27 of 27** with a **fake** band, no real band. It drives the page by element id, so it does not prove that the band card is visible on screen; that is covered by `nav_e2e`.
- Installability check (`pwa_check`): no installability errors, worker controls the page, cache `stressguard-shell-v4` holds 18 files including `js/nav.js`, no manifest errors.

### 12d. NOT tested (do not assume)

- A real phone, a tablet, an iPhone, a foldable. Only one headless Edge and the browser's size emulation were used.
- A screen reader, voice control or a full keyboard-only walk by a person. Keyboard use was driven by script (Enter on a menu link, the first Tab stop, the focus after a screen change).
- Lighthouse and axe (downloads, need a yes).
- A real phone, tablet, iPhone, screen reader, Lighthouse or axe on the live copy (the signed-in screens were run live in headless Edge, see 12f).
- Not built, so not tested: right-hand info panel, toast, bottom sheet, a fifth menu item (Scan, AI chat, Baseline have no feature behind them yet).

### 12e. Deployed and checked live (2026-12-27, after the owner's yes; web project only)

Deployment `stressguard-th9tnhfac` at the usual address. Checks run against the live address: **18 of 18 files byte-identical** to the local ones (sha256); one `Content-Security-Policy` header with `connect-src` the backend only; `Permissions-Policy` with `bluetooth=(self)`; `/sw.js` has its own policy and the cache name `stressguard-shell-v4`; installability check: no installability errors, no manifest errors, worker active and controlling the page, `js/nav.js` in the stored files; headless Edge on the signed-out pages (`design_live`, limited to the live web address): **8 of 8** (both themes, six widths, contrast, 44 px controls, no sideways scroll, theme button, no flash on reload, no script error or policy violation).

**Backend and engine were not redeployed.** The signed-in screens were exercised live afterwards, see 12f.

### 12f. The signed-in screens run on the live copy with one made-up person (2026-12-27, after the owner's "Yes, create it")

Script kept outside the repository, limited to the two live addresses. One made-up person (e-mail ending in `@example.test`, random password kept only in memory and a private scratch file, never printed), SIMULATED demo data only. **45 of 45 checks passed** on the first run: the same walk as the local run (12b) on the live copy (sign up lands on Home, every menu link by click and Enter, back and forward, unknown address, skip link, consents on the Account screen, 1,065 SIMULATED summaries on Devices with the "Go to Home to analyse" link, analysis on Home with a SIMULATED result, History list, "View" back on Home, delete dialog, both themes on all four screens at six widths, phone bottom bar, tablet and wide side menu with the collapse button, reload on `#/devices` with the splash, reduced motion, sign out and in), then **the person was erased from the Account screen** (a wrong password was refused first; the correct one signed the person out, removed the menu and the screen from the address) and the live server then answered 401 to the old login. The browser talked to the two live addresses only and reported no script error or policy violation (503 answers during the server's cold start were allowed for). Screenshots were looked at (home dark 1440, history light 390): nothing wrong seen.

Live leftovers of this check: the audit-log rows of that person and one "Erased account" organisation (the log is kept on purpose, see `SECURITY.md`). **Not proven:** no direct look into the Neon database; one headless Edge; simulated data only; no real phone.

### 13h. Info panel and notification centre (built and tested on this computer; pushed as `f62a9f6`, deployed live, see 13i)

- **Unit tests: 337 pass, 0 fail.** New files `notices.test.mjs` (the log: order, cap of 30, unread count, cut words, no entry without words, clear, listeners; the bell's words and count; the panel's honest text and one word per kind), `info.test.mjs` (four screens, "Loading..." until loaded, real zeros, newest time, same scale words as the gauge, limits stated, no request), `classnames.test.mjs` (class names of the two new modules are used nowhere else and all have a rule); more tests in `nav.test.mjs` (the router callback), `structure.test.mjs` (sign-out empties the list and the panel; events only while signed in), `typography.test.mjs` (sizes of the new text). **Break-it: 11 of 11 deliberate breaks caught.**
- **Browser run on the real local stack (headless Edge, one made-up person): 33 of 33** (`info_e2e.mjs`), run three times in all. The first run found two real faults the unit tests could not see: the new style reused the banner's class name `notice` (the banner became 3,675 px tall), and on phones the header was `position: static` so the notification panel was placed a whole screen down. Both fixed; a check for the banner height and a check of the panel's place at 320, 360, 390, 768, 1024 and 1440 px were added. One later run stopped on a 40 s wait in the delete step; extra diagnostics were added and the next two runs passed, so that stop is **unexplained**. Checked: info column to the right at 1440 px and always open; closed fold-out of at least 44 px on a fresh load at 390 px; under the screen at 1200 px; opens by itself when widened; a brand-new person shows real zeros and Off; the panel follows the four screens; consents On read back from the server; the made-up count equals the server's (1065); saved-results count equals the server's; the bell: no count at the start, count 1 then 2 after two consents, name "Notifications, 2 new", opening clears the count and moves the focus to the title, Escape and a click elsewhere close it, Close and Escape return the focus to the bell; the list has the real events (two consents with their names, "Added 1065 made-up summaries" = the server's number, "Analysis saved" with the index and level the server stored, "Deleted ... saved results"); with the network switched off the list says the analysis failed and the server cannot be reached (Problem), back online it says the server answers again; sign-out closes the panel and empties the list and the panel; signing in again starts empty; both themes at six widths for contrast, 44 px controls and sideways scroll, with the info panel and with the bell panel open; no script error or policy violation (the failed requests made on purpose while offline are excluded).
- **Older browser run again: 16 of 16** (`dash_e2e.mjs`: overview and text sizes). The only change to it: the bell's number badge (13 px) is on its list of short labels.
- **NOT tested (do not assume):** the band entries (connected, lost, session ended), the "not enough data" entry and the data-file download entry in a browser (no band; a download writes to the Downloads folder): code paths only. The info panel and bell were not seen on the live copy (not deployed). No real phone, tablet, iPhone or screen reader; no push messages exist, by design.

### 13i. Info panel and notification centre on the live copy (2026-12-27, after the owner said "Yes, go live"; web project only)

- **Deploy:** `stressguard-ojwwsfg3v` at `https://stressguard-web-woad.vercel.app`. **21 of 21 files identical to the local ones (sha256), 0 different.** Cache name live `stressguard-shell-v6`. Headers unchanged: one content policy with `connect-src` for the backend only, `camera=()`, `microphone=()`, `geolocation=()`, `bluetooth=(self)`, `usb=()`, `payment=()`, `X-Frame-Options: DENY`, `nosniff`, HSTS.
- **Installable:** the page is controlled by the worker; installability errors none, manifest errors none. **Signed-out pages: 8 of 8** (`design_live.mjs`).
- **One made-up person on the live copy** (address ending in `@example.test`, random password never printed, `SIMULATED` demo data only), headless Edge: **29 of 29 checks, exit 0** (`live_panels.mjs`, the earlier live driver plus the panel checks). The made-up person was erased through the page at the end; afterwards the live server answers **401** to its sign-in, the private credential file is deleted, and the browser talked to the two live addresses only.
  - Info panel: new person shows consents Off, zero summaries, "None stored", zero saved results; after two consents it reads On from the live server; the made-up count equals the server's (1065); the saved-results count equals the server's; at 1440 px it is a column to the right of the screen, level with its top, always open.
  - Bell: no count at the start; after two consents the count is 2 and the name is "Notifications, 2 new"; the list has the two consent events with their names (Done); the demo-data entry says "Added 1065 made-up summaries", the number the live server stores; the analysis entry carries "Index 63, level Moderate." as stored on the server; Escape closes the panel and the focus returns to the bell; the panel sits inside the screen at 320, 360, 390, 768, 1024 and 1440 px (under the header, above the bottom menu on phones); after the erasure the panel is closed and empty, the info panel is empty and the bell is hidden.
  - Looks: both themes at six widths (contrast of every drawn text, 44 px controls, no sideways scroll) with the info panel and with the bell panel open; signed-in text sizes at 320, 390 and 1440 px: smallest drawn text 12 px, everything under 14 px is a badge, chip, scale label, chart label, menu label or the bell's number badge (13 px). The "Not a medical device" banner is a normal height (172 px at 390 px). No script error, no policy violation, no failed file.
- **NOT tested (do not assume):** band entries (connected, lost, session ended), the "not enough data" entry and the data-file download entry (code paths only); the offline entries on the live copy; a real phone, tablet, iPhone or screen reader; the CI result of `f62a9f6` was not read.

### 13j. Sleep and mood check-in (built and tested on this computer on 2026-12-27/28; pushed and deployed live, see 13l)

What was built: three endpoints (`PUT /checkins/{day}`, `GET /checkins`, `DELETE /checkins/{day}`), migration `V9`, a fourth consent `WELLNESS_CHECKIN`, a new screen "Check-in" with a form and a grid of the last 28 days, and the matching lines in the info panel, the notification bell, the data export and the erasure. Everything typed in is labelled `USER_ENTERED`; the stress analysis does not read it; there is no "recovery", "readiness" or "sleep" score.

- **Backend: 302 tests, 0 failures, 0 errors** (`mvn -o -B verify`, one full run after the last backend change; 285 before, so 17 more: `CheckinApiTest` 16 and one new rule in `ArchitectureTest`). A stale report file of a class that no longer exists (`auth.FixedWindowRateLimiterTest`, 3 tests, dated 2026-12-25) sits in `backend/target` and must not be counted. Changed existing tests: `MigrationTest` (nine migrations, V9 checks, the DELETE-grant list), `DatabaseSecurityTest`, `StrictOwnerErasureTest` (a check-in is counted and gone), `ConsentApiTest`, `ApiContractTest` (50 endpoints), `RbacTest` (three rows), `ArchitectureTest` (the new module may know only the shared code, the audit log and the consent module), `TenantIsolationTest` (three catalogue entries), `AccountDataTest` (export and erasure count the notes).
- **Real fault found by the backend run, and fixed:** the application's JSON reader turned `2.5` into `2` for a whole-number field, so a mood of `2.5` was stored as 2 and answered 201. The check-in now has its own strict reader (`WholeNumber`): only a real whole number is accepted; `2.5`, `3.0`, `"3"`, `true`, text and lists answer `400 HTTP_400`. **The same silent rounding is expected on older endpoints**: for example `heartRateBpm` in `POST /biometrics` is a plain `Integer` read by the same default reader. This was read from the code and **not tried with a request**; those endpoints were not changed.
- **Web unit tests: 367 pass, 0 fail** (337 before; 29 new in `checkin.test.mjs`, 1 more for the fault below; eight older tests were changed on purpose: five screens, cache name `v7`, 22 files, the consent wording, and so on).
- **Browser run on the real local stack (headless Edge, one browser, one made-up person on a throw-away database, a throw-away PostgreSQL container): 59 of 59 checks** (`checkin_e2e.mjs`, script kept outside the repository). The last run was on the final code. Checked: the menu has five entries; the screen opens with its own address, tab title and focus on its heading; with the consent off it says so, the three answers are greyed out and there is no save button; turning the consent on from the screen; empty and wrong input (`abc`, `25`, `7.123`, `-1`) is refused in words and nothing is stored; a save stores exactly what was typed with source `USER_ENTERED`; saving again replaces the whole day (an answer left out is removed); a day in the grid, an older day (looked up on the server) and a reload; tomorrow, 400 days back and an empty date are refused; the question dialog before a delete (names the day, says it cannot be undone, the focus is on the safe button, "Keep it" deletes nothing); a day already deleted elsewhere is shown as the server's answer; the older question dialog for saved results still has its own words; consent off with a saved day (greyed out, delete works, a forced save answers 403, reading answers 200); `2.5` answers 400, a future day answers 400, smuggled `userId`, `orgId` and `source` are ignored, no token answers 401; ten notes give a summary that equals plain arithmetic over the server's numbers; keyboard Enter and Space open a day; contrast, 44 px controls and sideways scroll in two themes at six widths; the data export lists the notes exactly as stored and the database agrees; erasing the account names "10 sleep and mood notes" and leaves none in the database; after sign-out the screen holds nothing of the last person; no script error, no policy violation, no failed file.
  - **Layout fault found and fixed:** in the first run the day cells of the grid were only 31.8 px wide at 1024 px (the form and the grid sat side by side in a narrow column) and 41.7 px at 390 px. The two cards now stack unless each has room for the cells (24 rem), and on phones the grid card gives its side padding to the cells. After the change the cells are 56 px high at every width and, measured at 320, 360, 390, 768, 1024 and 1440 px, **36.8, 42.6, 46.8, 58.1, 74.3 and 74.3 px wide**. So the cells are **not 44 px wide at 320 and 360 px** (the project's own target); they are at least 24 px (the WCAG 2.2 AA minimum) and the whole day is also in the cell's name. This is a known limit of a seven-column grid on the narrowest phones.
  - **The first run had 4 failures and a crash that were mistakes in my driver, not in the page** (three times it read the bell while the bell was closed, once it expected the wrong number of days, and it parsed a value twice); corrected, and the count of new bell entries was corrected once more after a second look. **The delete step then failed in 6 of 10 runs and passed in 4** with the same page. Cause found with a log of every focus call and of the dialog's events: the dialog was closed, but its `close` event never arrived. Chromium sends that event together with the next drawn frame, and the headless test browser sometimes draws no frame. A real browser draws frames. The driver now forces one frame (a small screenshot) after each dialog button; after that, **5 of 5 runs passed 59 of 59** (the last on the final code, after the fix described below). This probably also explains the "unexplained" stop in 13h; that is **not proven** for that run.
- **Break-it on the server (65 checks, a made-up person, local stack): 64 as expected; the 65th was a wrong guess of mine.** Tried: no consent, empty and all-null notes, hours 24.01, -0.01, 100, `1e2`, 7.555 (three decimals), answers 0, 6, -1, 99999999999, text, objects, lists, `NaN`, `1e400`, `true`, `"3"`, `3.0`, `2.5`, `1e0`, broken JSON, a JSON list, `null`, a duplicate key, plain text, bad days (30 February, month 13, text, short, with a time, year 0000 and 9999, two days ahead, 368 days back, dots, spaces), a wrong content type (415), POST, PATCH and DELETE of the list (405), a bad token and no token (401), list sizes (clamped to 1 to 100 and page 0 or more, as documented for all lists; `size=abc` is 400), `from` after `to` (400), page 99999999999999 (400), 20 parallel saves of one new day (19 answers 200, one 201, one row), delete of a day without a note (404), delete twice (204, then 404). The 65th: a `;` in the web address (my "SQL" day) answers `401 UNAUTHORIZED`; an older endpoint does the same, so that is how the web layer turns such an address away before any controller, not a check-in fault.
  - **Not changed, noted:** the application has **no limit on the size of a request body of its own**: a 2 MB JSON body with an unknown extra field was accepted (200) and the extra field ignored. Seen on the check-in endpoint; other endpoints were not tried.
- **Break-it in the page (12 of 12 after the fix; 10 of 11 the first time).** Three quick clicks on Save and two submits at once each send one request; 22 odd texts for the hours (`7,5`, `07.50`, ` 8 `, `.5`, `7.`, `+7`, `1e1`, `7.5h`, Arabic and full-width digits, `0x10`, `7 5`, `--7`, `24`, `24.0`, `0`, `00`, `99`, `<b>`, a NUL character, `NaN`, `Infinity`) are each stored exactly as meant or refused before any request (22 of 22); fourteen clicks on cells in one moment leave the last day open and exactly one cell pressed; a mood of 9 put into the page by hand and a day in 2099 typed into the field are refused in words; the consent switched off on the server while the page still shows a working form: the server answers 403 and the screen shows why and greys the form out. **The first run found a real fault:** a form submitted by hand while saving is switched off reached a missing save button, threw an error after the screen had been marked busy, and left it busy. Fixed (the save is stopped first and the person is told "Saving is switched off"); a unit test and a browser check (turn the consent on again from the screen, then save) were added.
- **NOT tested (do not assume):** a real phone (the Pixel 7a was not used), tablet, iPhone, Safari, Firefox or any browser except headless Edge; a screen reader; Lighthouse or axe (not run); the day change at midnight in a time zone far from UTC (the server's one-day allowance is tested on the API, the page was not run across midnight); long use, many people at once, load; the migration `V9` on the **live** Neon database (it ran only on a local PostgreSQL 16 container and in the test containers); the live copy (nothing was deployed); other endpoints' request size; the CI result of this change (nothing is pushed). The consent text is short and not legally reviewed.


### 13k. Real data only (built and tested on this computer on 2026-12-28; pushed and deployed live, see 13l; web page only)

What was built: the page shows, counts, charts and analyses only real data (`MEASURED`, `USER_ENTERED`) unless the person switches made-up demo data on (Devices and data screen). The choice is kept in memory only. See `CHANGELOG.md` for the list of changes and limits.

- **Web unit tests: 386 pass, 0 fail** (367 before; 19 new in `realdata.test.mjs`). They check: which labels count as real; the counting, the forced real basis for the analysis and the charts, the filter and the paging of saved results (page number kept inside the list, bad input gives an empty list), the exact words of the "left out" line (silent when nothing is left out, singular and plural, the "older ones were not checked" text, no id because it is drawn on two screens), the Devices box (only real kinds listed, the hidden count, the button), Analyse (one choice or two), History and Home texts, the info panel, the "not enough data" text, the start state and the reset at sign-out (read from `app.js`), no storage of the choice, no request or storage in `realdata.js`, sign-out emptying ten boxes, the five drawing functions stopping when nobody is signed in, and the race guard. **Mutation check:** five deliberately broken copies of `realdata.js` (basis not forced, filter widened, made-up data counted while hidden, the "older ones" line dropped, the page number not kept inside the list) were run and each was caught by at least 2 tests (my first script stopped after the first copy because of a typo in a search text and left the file changed; I restored it from a saved copy, checked that it was identical, and ran the other four). Two older tests changed on purpose (23 files instead of 22, and the list of old caches); the cache name is now `v8`.
- **Browser run on the real local stack (headless Edge, one browser, one made-up person on a throw-away database and PostgreSQL container): 47 of 47** (`real_e2e.mjs`, kept outside the repository). Checked: the start page text and description; the default Devices box (button to show demo data, no button to make it); Analyse with one real choice that cannot run on nothing; the path, overview and info-panel wording with nothing stored; real test records accepted; real summaries drawn on Home (every badge MEASURED, none SIMULATED); a real analysis saved with basis MEASURED only; switching on (focus on the way back, both choices, demo data made, a SIMULATED analysis); History listing both; switching off (focus on the switch, no demo control, one real choice, **no request for made-up summaries for the charts**, no made-up label anywhere on Home, the result card emptied, the line with the real number of hidden summaries, the ring showing the real result, History with only the real result, the info panel "(hidden)"); **hiding deleted nothing** (the server still held every made-up summary and both saved results); the delete question's numbers and that answering "Keep them" deleted nothing; a reload hides made-up data again; browser storage holds only the theme word and the sign-in; the switch works with Enter and the focus follows; the buttons are 44 px high; sign-out and sign-in again start with made-up data hidden and leave no box filled; contrast, 44 px controls and sideways scroll in 2 themes x 6 widths on Devices, History, Home and the demo box (4 sweeps); font sizes at 390 and 320 px; no script error or policy violation.
  - **The first full run had 2 failures: 1 mine, 1 real.** Mine: a check matched the word SIMULATED inside an explanatory sentence and not a data row (the check was narrowed to the rows). Real: after "Sign out", answers that were still on their way redrew the last person's overview, History and info panel into the hidden page, and the sign-out had never emptied six other boxes. Both fixed (see `CHANGELOG.md`); the run then passed 47 of 47.
- **Break-it in the page (`real_break.mjs`): 16 of 16** (the first run had 3 failures and a crash that were my own arithmetic: 24 clicks starting from "on" end "on", not "off"; fixed in the driver). Tried: a demo analysis running while made-up data is switched off in the same moment (the result is saved and still labelled SIMULATED, but is not drawn; the busy state is cleared; History says one saved result is left out); 25 switches in one moment, then 25 more (the screen stays consistent; no made-up summaries fetched for charts in 113 requests); demo data being made while switched off (nothing made-up comes onto the screen; the hidden count equals the server's); switching and signing out in the same moment (no box filled afterwards); no script error. Found while writing this run, and fixed before it: the race above.
- **Older drivers run again on the final code:** dash 16 of 16, info 33 of 33, nav 40 of 40, check-in 59 of 59, account 32 of 32, band (a fake band) 27 of 27. Changed on purpose: each now presses "Show made-up demo data too" before it makes demo data; four expected texts changed (info panel zeros "0 (hidden)" and "No real summary stored", the bell now has two entries after demo data because switching on is an event, the Home path text); the dash and info drivers wake the headless browser after the delete dialog click, because a headless browser can miss the dialog's close event (as in 13j).
- **Test data:** the real-data checks used records posted straight to the local throw-away stack: the demo builder's output relabelled `MEASURED` on a band-type device. **No real band was used and these are not real measurements.**
- **NOT tested (do not assume):** a real phone or a real band with this switch; tablet, iPhone, Safari, Firefox or any browser except headless Edge; a screen reader; Lighthouse or axe; more than 100 saved results in a browser (only the unit test); the live copy; the backend was not run again (only the web page changed; last full run 302 of 302 before this change).


### 13l. Pushed and deployed live (2026-12-28, after the owner's "Yes, commit and push", "Yes, push it live" and "Yes, deploy the backend")

- **Pushed:** one commit, `1dcc082` (check-in and real data only together, because the same files hold both), on top of `b8cca13`; the remote head was read back. The secret scan found nothing. The GitHub checks of this commit were **not read** when this was written.
- **Web page deployed** as `stressguard-akjqagyqc` (Vercel, project `stressguard-web`): **24 of 24 files identical** to the local files (the 22 files of the worker list, `sw.js` and `index.html`); worker cache `stressguard-shell-v8`; the start page says "real data only"; security headers unchanged (CSP, nosniff, no-referrer, HSTS). 386 of 386 web tests had passed just before.
- **Backend deployed** as `stressguard-ida1a29n0` (Vercel, project `stressguard-api`, by hand from `backend`): **302 of 302 backend tests** were run again on the committed code right before. The live logs show Flyway at version 8, then "Migrating schema "public" to version "9 - wellness checkins"" and "Successfully applied 1 migration ... now at version v9 (execution time 00:00.129s)"; the other two copies that start at once found the schema "up to date". The log also shows one `tuple concurrently updated` while the three copies set up the restricted database role at the same moment; the start script retried ("try 1 of 3") and the role was ready, as designed (see 4f). Health answered 200 after a cold start (7.8 s for the first request; the application reports 15 to 16 s to start).
- **The live API description lists 50 operations**, including `GET /api/v1/checkins`, `PUT /api/v1/checkins/{day}` and `DELETE /api/v1/checkins/{day}`. Without a sign-in the three check-in routes, `GET /consents`, `GET /me/export`, `GET /predictions` and a sign-in with a wrong password all answer **401**.
- **Live checks that need no sign-in (run after the deploy, read-only, headless Edge, 11 of 11 passed):** the live start page loads; the service worker becomes active and the cache `stressguard-shell-v8` holds 23 files; the page says "real data only" and no longer offers demo data first; the page shows "Server ready" (its health call to the live backend works); the new modules (`checkin.js`, `realdata.js`, `nav.js`) load in the live page; no console error or warning; opening `#/checkin` while signed out shows the sign-in page, not the check-in form. The live backend answers the browser's pre-flight request for `PUT`/`DELETE /checkins/{day}`, `GET /checkins` and `PUT /consents/WELLNESS_CHECKIN` with the right allowed address (only the live web page) and refuses another site with 403. The driver is not in the repository.
- **Browser-pane quirk (not a page fault):** in the built-in browser pane of the desktop app the live page logged "An unknown error occurred when fetching the script" and no service worker was registered there; the same live `sw.js` registered and activated in headless Edge, and the live file is served with status 200, the right type and identical content. So this looks like a limit of that pane; it was not investigated further.
- **NOT done (do not assume):** no person was created on the live copy in this step (it was **not done**: the page's sign-up asks for a password, and the assistant does not type passwords into a live site), so the check-in screen and the real-data-only switch were **not used live with a person**; the owner can try them (sign up with a made-up address, switch the check-in consent on, save one day, then use "Delete my account..." on the Privacy and account screen to erase it); the live GitHub checks; a load test; a check of the Neon database beyond the Flyway lines. The live database now holds the made-up test people of earlier runs (and no data from the check-in).


### 13m. Start page on a phone (built and tested on this computer on 2026-12-28; pushed and deployed live the same day; web page only)

- **What changed:** the sign-in card comes before the long explanation on a phone (see CHANGELOG). Found by looking at the live page at 390 px: the card started about 1,300 px down.
- **Web unit tests: 391 pass, 0 fail** (386 before; 5 new in `landing.test.mjs`): the order of the parts in the page, the intro holding only the heading and one paragraph, the honesty text still on the page and not hidden, the layout rules (one column with named areas on a phone, two columns from 940 px with the card spanning both rows), and the new class name used once. **Four deliberately broken versions were each caught** (long text before the card, phone areas swapped, card not spanning, long text hidden). A first mutation script failed on a Windows path and left `index.html` changed; it was restored from a copy and compared byte for byte before anything else was run, and the test itself had one wrong line (it matched the word "hidden" in normal text) that was fixed.
- **Browser run on a throw-away local static server (127.0.0.1, headless Edge, 19 of 19 checks):** at 320, 360, 390, 768 and 1,280 px wide: no sideways scrolling; the order intro, card, explanation in the page; on a phone the card starts at 649 px (320 wide) and 545 px (360 and 390 wide) and the explanation comes after it; at 1,280 px the explanation is on the left under the heading and the card on the right. Screenshots were looked at at 390 and 1,280 px.
- **Deployed live** after the owner's "Yes, push it live" as `stressguard-cbvhkccnn` (Vercel, project `stressguard-web`; the backend was not touched). **24 of 24 live files identical** to the local files. The same layout run against the live address: **19 of 19**, same numbers as on the local server (card at 545 px on a 390 px phone, 649 px on 320 px, two columns at 1,280 px, no sideways scrolling). The 11 read-only start-page checks of 13l pass again on the new deploy.
- **Not tested (do not assume):** a real phone, iPhone, Safari, Firefox, a screen reader, a Lighthouse or axe run; the GitHub checks of this commit were not read when this was written. The signed-in screens were not touched, so the older browser runs were not repeated.
