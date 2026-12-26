# Security (Phase 3 backend core, Phase 5 database and API)

This page says what is protected, how, **how it was checked**, and - just as important - what is **not** protected yet. Read section 3 before putting real people's data into this system.

> StressGuard is not a medical device. Nothing in it diagnoses a condition or supports decisions about employment. Since Phase 5 the system can store **a person's own heart-rate, HRV, respiration, temperature, EDA and step summaries**. That is sensitive data. No stress score is computed yet. Read section 3 before putting any real person's data into this system.

## 1. Controls that exist, and the test that proves each one

| Area | Control | Checked by |
|---|---|---|
| Passwords | Argon2id (19 MiB memory, 2 passes, 1 lane, random salt); 12-128 characters; not the e-mail; not "aaaaaaaaaaaa"-style | `PasswordServiceTest`; hash prefix checked in `AuthFlowTest` and `PlatformAndDocsTest` |
| Sign-in answers | Wrong password, unknown e-mail, locked, suspended, not activated: **the same 401 and the same text** | `AuthFlowTest` |
| Brute force | Account locks after 5 wrong passwords in a row (15 minutes); the right password does not help while locked; wrong *current* password in change-password counts too; per-client rate limit on `POST /auth/**` (429 + `Retry-After`) | `AuthFlowTest`, `RateLimitIntegrationTest`, `FixedWindowRateLimiterTest` |
| Access tokens | HS256 only, 15 minutes, issuer checked. Token carries only ids (no role, no e-mail). Person, role and organisation state are loaded from the database on every request | `TokenAttackTest` (12 cases) |
| Token attacks refused | no token, garbage, expired, changed signature, swapped payload, wrong secret, `alg: none`, other algorithm with the real secret (HS384/HS512), other issuer, unknown person, wrong organisation | `TokenAttackTest` |
| Refresh tokens | 256-bit random, **only the SHA-256 is stored**, single use, rotation, hard end of session after 30 days; replay of a used token ends the whole session and writes `REFRESH_REUSE_DETECTED` | `AuthFlowTest` |
| Immediate effect | suspension of a person or organisation, role change and password change act on the very next request | `RbacTest`, `AuthFlowTest` |
| Authorisation | Permission check on every endpoint (`@PreAuthorize`) + business rules (who may give which role, last admin, no self-targeting) | `RbacTest` (36 endpoints x 6 roles, plus "no token = 401" for those endpoints; `change-password` is covered in `AuthFlowTest` instead), `StructureAndPeopleTest` |
| Tenant isolation | Service filter **and** PostgreSQL row-level security **and** composite foreign keys **and** column privileges. Another organisation's id answers exactly like an id that does not exist | `DatabaseSecurityTest` (18, straight at PostgreSQL as the app role), `TenantIsolationTest` (12, every endpoint) |
| Platform operator | Super Admin reads organisations and the platform audit log only; never people, branches or departments | `RbacTest`, `DatabaseSecurityTest` |
| Audit | Login, failures, changes, denials. Append-only for **every** database role (trigger). Contains no password or token | `AuditTest`, `DatabaseSecurityTest` |
| Errors | One format, request id on every answer, generic text for unexpected errors, no stack trace | `AuthFlowTest`, `AuditTest` |
| HTTP headers | `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store` | `AuthFlowTest` |
| CORS | Closed unless an origin is listed in `STRESSGUARD_CORS_ORIGINS`; no cookies are used | `PlatformAndDocsTest` |
| Input | Bean validation; JPA/JDBC parameter binding (no string-built SQL); `%` and `_` in search are plain characters; page size capped at 100 | `StructureAndPeopleTest`, `TenantIsolationTest` |
| Actuator | Only `health` and `info`; health shows no details | `PlatformAndDocsTest` |
| Secrets | No secret in the repository. The JWT secret has no default (application refuses to start without 32+ characters). No default account: the first Super Admin comes from the environment, once | `ConfigDefaultsTest`, smoke test (see `TESTING.md`) |
| Architecture rules | module boundaries (including the three wellness modules), no controller touches a repository, no entity leaves a controller, **only `RetentionService` may create the background-job identity** | `ArchitectureTest` (14) |
| **Personal data is private to the person** (Phase 5) | Devices, consent and summaries are readable only by the person they belong to, **inside the same company too**: not by the Org Admin, HR, a branch manager or the Super Admin. Two walls: the service asks for "my rows"; the database policy requires `user_id = app_user()` | `PersonalDataSecurityTest` (14, straight at PostgreSQL as the app role), `BiometricIngestionTest`, `DeviceApiTest`, `TenantIsolationTest` |
| **Consent first** | Summaries are accepted only while the person has an effective `BIOMETRIC_PROCESSING` consent for the current notice version; withdrawal stops new data at once; the consent log is append-only for every role including the owner | `ConsentApiTest`, `BiometricIngestionTest`, `PersonalDataSecurityTest` |
| **Honest data labels** | MEASURED, SIMULATED, USER_ENTERED and UNAVAILABLE cannot be mixed up: rules in the application **and** in the database (CHECK constraints, a trigger, composite foreign keys). A simulator can never produce MEASURED data | `PersonalDataSecurityTest`, `BiometricIngestionTest` |
| Input validation of summaries | Every range checked; all-or-nothing batches of at most 1000; every problem reported with its record and field; times not in the future or older than the retention period | `BiometricIngestionTest` (21) |
| No biometric value in logs | The audit log of every Phase 5 event holds counts and ids only. The retention failure log holds the exception class only | `BiometricIngestionTest`, `RetentionTest` |
| Retention | Raw summaries are rolled up into daily summaries after 90 days (default) and deleted; daily summaries after 730 days. One atomic statement; a failure rolls everything back and is audited | `RetentionTest` (6), `PersonalDataSecurityTest` |
| Least privilege | The application role cannot edit a measurement, cannot delete a consent, cannot delete a device or person; only the retention job can delete summaries | `PersonalDataSecurityTest`, `MigrationTest` |
| Start-up order | A missing or too-short secret now stops the application **before** any migration touches the database | `StartOrderTest` (3) |
| API contract | Every endpoint is in the OpenAPI description (and nothing else); every failure has the same shape; every list the same paging | `ApiContractTest` (7) |

Proof that the tests can fail: the isolation and permission protections were broken on purpose, one at a time, and the matching tests failed each time (`TESTING.md`, "Mutation check"). The Phase 5 protections were checked the same way: opening the person-level policy, opening the delete policy to everybody, removing the source/device trigger, removing the consent check, and adding a second user of the job identity - each one made the matching tests fail, and the files were restored byte for byte afterwards.

## 2. Roles

| Role | Can |
|---|---|
| SUPER_ADMIN | list, read, suspend and reactivate organisations; read the platform audit log. Cannot see people, structure or any personal data |
| ORG_ADMIN | everything inside own organisation: structure, people, roles, own audit log |
| HR_MANAGER | read structure and people; add and edit employees |
| BRANCH_MANAGER | read structure; read people of own branch |
| EMPLOYEE | read own organisation and structure |
| INDIVIDUAL | own personal space only |

Every role except SUPER_ADMIN can manage **only its own** consent, devices and summaries. No role can read anybody else's. Group views for managers and HR are planned as aggregates only (Phase 7) and do not exist yet.

Details and the permission table: `DATABASE_SCHEMA.md`.

## 3. Known limits and open risks (honest list)

These are **not** solved in Phase 3. Items marked **[before real users]** should be solved before real people sign up.

### Identity and access

1. **No e-mail module** **[before real users]**. E-mail ownership is never verified: anyone can register with any address. Invited people can only activate when the server runs with `STRESSGUARD_EXPOSE_ACTIVATION_TOKEN=true`, which is a **development-only** setting (the token is returned to the inviter). With the default (`false`) invitations wait for the mail module.
2. **No password reset** **[before real users]**. A forgotten password cannot be recovered. There is also no admin "reset password".
3. **No MFA** (planned Phase 8). A stolen password is enough to sign in.
4. **Open registration**. Anyone can create an individual account or a whole company organisation. No approval, CAPTCHA or e-mail check, so spam sign-ups are possible.
5. **E-mail enumeration**. Registration and invitation answer `409 EMAIL_TAKEN` for an address that exists anywhere on the platform (e-mail is unique across all organisations). Sign-in itself does not reveal it.
6. **Account-lock denial of service**. Anyone who knows an e-mail address can lock that account by typing 5 wrong passwords, repeatedly. The per-client rate limit only slows this down.
7. **Same-second gap**. Tokens carry whole seconds. A token issued in the same wall-clock second as a password change is not invalidated by it. All other older tokens are.
8. **HS256 shared secret**. Whoever holds `STRESSGUARD_JWT_SECRET` can create a token for any person. Rotating it signs everybody out. When other services must verify tokens, switch to asymmetric signing.
9. **Revocation depends on the per-request database check.** If someone later caches that check for speed, suspensions would lag by up to the token lifetime (15 minutes). Keep it, or add a revocation list.
10. **No session overview** for users ("sign out my other devices") beyond change-password.

### Network and operation

11. **Rate limiter lives in one instance's memory.** Counters reset on restart and are not shared. Run **one instance** until a shared store (Redis, planned) exists. Cleanup of old counters only starts above 50,000 entries, so a flood from very many addresses or paths within one minute can grow memory.
12. **Client IP = the address the server sees.** Behind a proxy that is the proxy's address, so all clients share one rate-limit bucket and the audit log shows the proxy. Configure trusted forwarding together with the proxy before deploying.
13. **TLS is not handled by the application.** Terminate HTTPS at a reverse proxy and set HSTS there. Never expose the plain HTTP port.
14. **API description is public** (`/v3/api-docs`, `/swagger-ui.html`) and there is **no switch to turn it off yet**. Block those paths at the proxy in production.
15. **The local compose database owner is a PostgreSQL superuser** (how the official image works). Superusers bypass row-level security. The application never connects as that user. For a real deployment use a managed database with a **non-superuser** owner (`DEPLOYMENT.md`).
16. **The bootstrap admin password sits in the process environment** until you remove it. Remove it after the first start.
16a. **Fixed in Phase 5: migrations used to run before the secret check.** Found in the Phase 3 smoke test: with a missing or too-short `STRESSGUARD_JWT_SECRET` the application refused to start but Flyway had already applied pending migrations. Now the settings are validated first (`SettingsBeforeMigrations`); `StartOrderTest` starts the real application with a bad secret and checks that the database stays empty, and failed when the fix was removed.

### Data

17. **Audit noise.** Every denied request writes an `ACCESS_DENIED` row that echoes the **requested path**. A signed-in person can fill their own organisation's audit log with such rows, and the path is text they typed. Retention, partitioning and size limits of the audit log are not designed yet.
18. **No erasure or export of a person's data** **[before real users]**. The application role has no DELETE right on people, devices or consent (on purpose, tested); it can only delete summaries through the retention job. A controlled, audited erasure and export process (GDPR-style rights of access, erasure and portability) is not built (Phase 8). Withdrawing consent stops **new** data; it does not delete what is stored.
19. **No encryption of data at rest** beyond what your disk or managed database offers **[before real users]**. Phase 5 now stores health-related summaries in plain columns. Anyone who can read the database files, a backup, or who connects as the database owner (a superuser bypasses row-level security) can read them. Field-level encryption and key management are Phase 8 work.
20. **Backups and point-in-time recovery**: none yet. Retention exists only for the two summary tables; the audit log, consent log and the other tables have no retention rule.

### Wellness data (Phase 5)

25. **The label MEASURED is a claim, not proof.** The database checks that a MEASURED record names a real (non-simulator) device of the same person, and that a simulator can only produce SIMULATED data. But which type a device has is declared by the person who registered it, and the API has **no device authentication** (no device keys or pairing): anything with the person's access token can send MEASURED records for the person's real device. A person who wants to can type in numbers. Treat the data as "reported by the person's own app and devices", never as verified.
26. **The privacy notice does not exist yet.** `policyVersion` is only a label that consent refers to. There is no notice text, no consent screen, no record of what the person was shown. **Consent between employer and employee may not count as freely given** under some laws (for example in the EU); whether and how consent can be the legal basis for a company is a question for a lawyer, and this software does not answer it.
27. **The retention periods (90 and 730 days) are defaults chosen by us**, not legal advice. Set them with your privacy officer. They run once a day; between two runs data can be a little older than the limit.
28. **First write wins.** A record that was stored cannot be corrected through the API: sending the same window again with a different value is counted as a duplicate and ignored. A correction function does not exist.
29. **A person can read every raw summary of their own** (no minimum group size applies to their own data). **Aggregated views for managers, minimum group sizes and consent checks for sharing do not exist yet** (Phase 7), so today no manager sees any person's data, not even summarised.
30. **The retention job can read all raw summaries** while it runs (that is what rolling up means). Only `RetentionService` may create that identity, enforced by a build test; code review must keep it that way.
31. **Time**: `recordedAt` is trusted within limits (not more than 5 minutes ahead, not older than the retention period). A device with a wrong clock inside those limits stores wrong times. Days are UTC days; no time-zone display exists.
32. **Duplicate protection covers the same device and start time only.** Two different devices measuring the same minute are two records (on purpose); nothing merges them.
33. **The rate limiter does not cover the new endpoints** (it covers `POST /auth/**`). A signed-in person can send many requests. The 1000-record cap per request and the token lifetime are the only limits. A limit per person is not built.
34. **`stress_predictions`, `user_baselines`, `wellness_recommendations`, `notifications`, `reports` and `model_versions` have no writers.** The tables, policies and tests exist; the application cannot write to them yet. The promise that notifications never contain a biometric value is a rule for the code that will write them (Phase 6); nothing enforces it in the database.

### What was never done

21. **No load test, so no scalability or performance claim of any kind.** This includes the ingestion endpoint, the paged lists on large tables and the retention statement, which have only run on a few hundred rows.
22. **No external penetration test, no fuzzing, no automated dependency-vulnerability scan, no static security analysis tool** was run. The checks above are our own tests.
23. **No compliance claim.** No certification (ISO 27001, SOC 2, HIPAA, GDPR audit) exists or is implied.
24. The Docker/Kubernetes/CI/monitoring parts of the master prompt are **not built yet** (phase 9-10).

## 4. Rules for operators

- Keep `.env` out of git (it is in `.gitignore`). Use a secret store in real deployments.
- Use different secrets and database passwords for every environment. Never reuse the ones from this repository's tests.
- `STRESSGUARD_EXPOSE_ACTIVATION_TOKEN` must be `false` everywhere real people sign up.
- Do not run more than one instance (rate limiter) until Redis support exists.
- Do not point a browser origin at the API unless it is listed in `STRESSGUARD_CORS_ORIGINS`.
- Report a vulnerability privately to the project owner; do not open a public issue with exploit details.
