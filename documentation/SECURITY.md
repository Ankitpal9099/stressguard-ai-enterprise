# Security (Phase 3 backend core, Phase 5 database and API, connection to the AI engine, web screen)

This page says what is protected, how, **how it was checked**, and - just as important - what is **not** protected yet. Read section 3 before putting real people's data into this system.

> StressGuard is not a medical device. Nothing in it diagnoses a condition or supports decisions about employment. Since Phase 5 the system can store **a person's own heart-rate, HRV, respiration, temperature, EDA and step summaries**. That is sensitive data. Since the connection to the AI engine the backend can, on the person's request and with two consents, send their own signals to the engine and store a wellness index; the index is **not** a medical measurement and its accuracy on people is **not measured**. Read section 3 before putting any real person's data into this system.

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
| Authorisation | Permission check on every endpoint (`@PreAuthorize`) + business rules (who may give which role, last admin, no self-targeting) | `RbacTest` (39 endpoints x 6 roles, plus "no token = 401" for those endpoints; `change-password` is covered in `AuthFlowTest` instead), `StructureAndPeopleTest` |
| Tenant isolation | Service filter **and** PostgreSQL row-level security **and** composite foreign keys **and** column privileges. Another organisation's id answers exactly like an id that does not exist | `DatabaseSecurityTest` (18, straight at PostgreSQL as the app role), `TenantIsolationTest` (12, every endpoint) |
| Platform operator | Super Admin reads organisations and the platform audit log only; never people, branches or departments | `RbacTest`, `DatabaseSecurityTest` |
| Audit | Login, failures, changes, denials. Append-only for **every** database role (trigger). Contains no password or token | `AuditTest`, `DatabaseSecurityTest` |
| Errors | One format, request id on every answer, generic text for unexpected errors, no stack trace | `AuthFlowTest`, `AuditTest` |
| HTTP headers | `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store` | `AuthFlowTest` |
| CORS | Closed unless an origin is listed in `STRESSGUARD_CORS_ORIGINS`; no cookies are used | `PlatformAndDocsTest` |
| Input | Bean validation; JPA/JDBC parameter binding (no string-built SQL); `%` and `_` in search are plain characters; page size capped at 100 | `StructureAndPeopleTest`, `TenantIsolationTest` |
| Actuator | Only `health` and `info`; health shows no details | `PlatformAndDocsTest` |
| Secrets | No secret in the repository. The JWT secret has no default (application refuses to start without 32+ characters). No default account: the first Super Admin comes from the environment, once | `ConfigDefaultsTest`, smoke test (see `TESTING.md`) |
| Architecture rules | module boundaries (including the four wellness modules), no controller touches a repository, no entity leaves a controller, **only `RetentionService` may create the background-job identity**, **the analysis module knows only shared, audit, consent and biometrics, and only it uses the engine settings** | `ArchitectureTest` (16) |
| **Personal data is private to the person** (Phase 5) | Devices, consent and summaries are readable only by the person they belong to, **inside the same company too**: not by the Org Admin, HR, a branch manager or the Super Admin. Two walls: the service asks for "my rows"; the database policy requires `user_id = app_user()` | `PersonalDataSecurityTest` (14, straight at PostgreSQL as the app role), `BiometricIngestionTest`, `DeviceApiTest`, `TenantIsolationTest` |
| **Consent first** | Summaries are accepted only while the person has an effective `BIOMETRIC_PROCESSING` consent for the current notice version; withdrawal stops new data at once; the consent log is append-only for every role including the owner | `ConsentApiTest`, `BiometricIngestionTest`, `PersonalDataSecurityTest` |
| **Honest data labels** | MEASURED, SIMULATED, USER_ENTERED and UNAVAILABLE cannot be mixed up: rules in the application **and** in the database (CHECK constraints, a trigger, composite foreign keys). A simulator can never produce MEASURED data | `PersonalDataSecurityTest`, `BiometricIngestionTest` |
| Input validation of summaries | Every range checked; all-or-nothing batches of at most 1000; every problem reported with its record and field; times not in the future or older than the retention period | `BiometricIngestionTest` (21) |
| No biometric value in logs | The audit log of every Phase 5 event holds counts and ids only. The retention failure log holds the exception class only | `BiometricIngestionTest`, `RetentionTest` |
| Retention | Raw summaries are rolled up into daily summaries after 90 days (default) and deleted; daily summaries after 730 days. One atomic statement; a failure rolls everything back and is audited | `RetentionTest` (6), `PersonalDataSecurityTest` |
| Least privilege | The application role cannot edit a measurement, cannot delete a consent, cannot delete a device or person; only the retention job can delete summaries | `PersonalDataSecurityTest`, `MigrationTest` |
| Start-up order | A missing or too-short secret now stops the application **before** any migration touches the database | `StartOrderTest` (3) |
| API contract | Every endpoint is in the OpenAPI description (and nothing else); every failure has the same shape; every list the same paging | `ApiContractTest` (7) |
| **Sending data to the AI engine** | Only after **two** consents (`BIOMETRIC_PROCESSING` and `STRESS_ANALYSIS`), only the person's own summaries, only signals (no name, e-mail, id of the person, company or device), real and demo data never together. HTTPS only (plain HTTP for localhost), key in a header, redirects refused, answer size capped, time-outs, no retry. The engine's text is never repeated or logged. The application refuses to start with a half-set or unsafe engine setting | `AnalysisApiTest` (15), `AiEngineClientTest` (10), `AnalysisIsolationTest` (2), `AnalysisLimitsTest` (3), `AnalysisNotConfiguredTest` (1) |
| **The engine's answer is checked** | Status, model (registered and `ACTIVE`, same clinical claim as the registry), level, ranges, data family, window and explanation. A failed check stores nothing and is audited by code | `AnalysisApiTest` (17 broken answers), mutation check M03 to M06 |
| **Stored results are private** | `stress_predictions`: the person inserts, reads and deletes their own rows; nobody else, not the Org Admin, HR, the Super Admin, the organisation as such or the retention job; no `UPDATE` for anybody | `PersonalDataSecurityTest` (straight at PostgreSQL), `AnalysisIsolationTest`, `TenantIsolationTest`, `RbacTest`, mutation check M12 |
| **No result in the audit log** | The analysis events hold counts, the data family, the status and the model name, never the index, level or confidence | `AnalysisApiTest`, mutation check M09 |
| No database connection while the engine works | A slow engine cannot use up the pool | `AnalysisApiTest` (reads the pool during the call), mutation check M11 |
| **Web screen: one address to talk to** (2026-12-27) | The page may contact only the backend named in `web/config.js`. The content policy has `default-src 'none'`, scripts and styles only from the same site, `connect-src` only the backend, `frame-ancestors 'none'`, `form-action 'none'`. The backend address is never read from the page address | `web/test/security.test.mjs`; in the browser a script's own `fetch` to the page itself was refused by the policy, and the 200 most recent requests in the browser's log (of 404 in that test) went to two addresses only (page and backend) |
| **Web screen: server text never becomes HTML** | No `innerHTML`, `outerHTML`, `insertAdjacentHTML`, `document.write`, `eval` or `new Function` anywhere; every text from the server becomes a text node; no inline script, no inline style attribute, no `on...=` attribute | `web/test/security.test.mjs` (scans the code; this is a rule check, **not** an attack test) |
| **Web screen: sign-out** | Ends the session at the server (the old refresh token answered 401 afterwards, checked in the browser), removes the tokens from the tab and clears **every field** of both forms, so the next person on a shared computer sees nothing | browser check 2026-12-27; `web/test/api.test.mjs`, `web/test/structure.test.mjs` |
| **Web screen: CORS** | The backend answers the page's own origin and refuses any other origin (403) | `curl` check 2026-12-27 against the local copy (page origin: allowed headers returned; `http://evil.example`: 403); `PlatformAndDocsTest` for the closed default |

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
33. **The rate limiter does not cover the Phase 5 endpoints** (it covers `POST /auth/**`). A signed-in person can send many requests. The 1000-record cap per request and the token lifetime are the only limits. Only the analysis has a limit per person (default 6 a minute, in one instance's memory, so it resets on restart and is not shared between instances).
34. **`user_baselines`, `wellness_recommendations`, `notifications` and `reports` have no writers.** The tables, policies and tests exist; the application cannot write to them yet. The promise that notifications never contain a biometric value is a rule for the code that will write them (Phase 6); nothing enforces it in the database. (`stress_predictions` has a writer since V7; `model_versions` holds one row put there by a migration.)
35. **Sending data to the analysis service is a transfer of health-related data to another service.** In the test copies both services run on the same platform account. Before real use you need a data-processing agreement with whoever hosts the engine, a decision about where it may run, and the privacy notice text for the new purpose (`STRESS_ANALYSIS`). The purpose and the check exist; the notice text still does not (see 26).
36. **One shared key between the backend and the engine.** Anybody who holds it can ask the engine to analyse any records (the engine stores nothing, but it would compute for them). It is a secret of the platform, not of a person. The engine has no rate limit and no per-caller identity. A leaked key means: set a new one in both projects and deploy both (`DEPLOYMENT.md` section 8).
37. **Stored results never expire.** Raw summaries are rolled up and deleted by the retention job; the results of analyses are not, and there is no retention rule for `stress_predictions`. Only the person's own `DELETE /predictions` removes them, and withdrawing `STRESS_ANALYSIS` does not. The privacy officer must decide a period before real use.
38. **The result is only as good as the formula.** The engine is a fixed, documented formula that nobody has validated on people; its thresholds were never checked against real data and its index is jumpy (`ai-engine/docs/MODEL_CARD.md`). An analysis result must not be used to judge, rank, discipline or treat anyone. The API labels it a wellness indicator and carries the disclaimer in every answer, but **nothing stops a client from hiding that text**.
39. **The label MEASURED reaches the engine as a claim** (see 25): a person who types in or forges values for a real device gets an index for them. That is their own data and their own result; but nobody should treat it as a measurement.
40. **When the engine is down or slow the analysis fails, it does not fall back** to a number computed in the backend. That is on purpose (no invented result), but it also means the feature depends on a second service, which on the free Vercel plan starts cold and may be cut off by the platform's time limit.
41. **The backend's startup log names the database host** (Hibernate prints the JDBC URL without the password). It was seen in the live logs; it is not new with the connection.

### The web screen (2026-12-27)

42. **The tokens are readable by a script on the page.** They live in `sessionStorage` (gone when the tab closes) because the backend uses bearer tokens, not cookies. If an attacker ever got a script to run on the page, the tokens would be theirs. The protection is the content policy and the rule "no HTML from server text", not a second barrier. An `HttpOnly` cookie would need backend changes and is not done. The access token lives 15 minutes; a refresh token works once.
43. **The page's defences were checked by rules, not by an attack.** `web/test/security.test.mjs` scans the files for forbidden calls and checks the content policy. Nobody tried to inject script into the running page; no penetration test, no fuzzing, no automated accessibility or vulnerability scanner was run.
44. **Open sign-up on a public test copy.** Anyone with the link can create accounts on the live backend (limited to 20 sign-up and sign-in calls a minute per address, in one instance's memory) and fill the free database. Accounts and demo summaries **cannot be deleted** through the API; only the owner of the database can clean them up. The screen asks people to use made-up data only, but it cannot enforce that.
45. **Demo data is created by the person's own browser** with the person's own token. The backend accepts it as `SIMULATED` from a `SIMULATOR` device, as designed, and cannot tell it from numbers a person forged by hand. That is harmless for `SIMULATED` (it is never mixed with real data), but it means an analysis of demo data proves nothing about the engine's accuracy.
46. **The consent texts on the screen are short and not legally reviewed** (see item 26). The screen shows the privacy-notice version number the server sends; there is still no real notice text, and nothing records what a person was shown.
47. **CORS is not authentication.** It stops other websites from reading answers in a visitor's browser; it does not stop anyone from calling the API directly. Adding a second web address means changing `STRESSGUARD_CORS_ORIGINS` and redeploying the backend.
48. **Cold start.** On the free Vercel plan the first request after an idle period took about 21 seconds once. The screen shows a "waking up" hint and waits up to 30 seconds per call, but a slow first visit is normal and can look like an error to a visitor who gives up early.
49. **A short outage keeps the stored session.** If the server cannot be reached while the page restores a session, the tokens stay in `sessionStorage` (so a reload a minute later works) and the page says so. Only an answer from the server (for example 401) removes them. The tokens are in the same place as before (item 42); this choice does not add a new place, but it does mean a tab left open on a shared computer keeps its session until it is closed or someone signs out.
50. **The installed app runs a service worker.** It stores the page's 15 own files in the browser (network first: newest file when online, the stored copy only when the network fails) and does not handle any call to another address, so it holds no token, no signal value and no result. Limits: (a) after a **bad** deploy the stored copy can keep showing the old page while offline (online, the newest file always wins); (b) `sw.js` has its own content policy with `connect-src 'self'` because the worker must download its own files (without it the install silently failed, `TESTING.md` 9g); (c) anyone who could change the site's files could change the worker, as with any script; (d) nobody attacked the worker.
51. **Real health readings can now be stored on a public test copy, and they cannot be deleted** (limit 18: no erasure or export; limit 44: open sign-up; limit 26: no reviewed privacy notice; limit 19/20: no encryption by us beyond the free database, no backup). Heart rate and variability of whoever connects a band end up in the free Neon database. The screen asks for a tick ("readings I store here cannot be deleted yet") before every connection and suggests a made-up e-mail address; the sign-up text no longer forbids real data but says what is missing. Only the owner of the database can remove rows by hand. **Do not give the link to people who should not store health data on a test copy.**
52. **Web Bluetooth.** `Permissions-Policy` now says `bluetooth=(self)` (it was `()`); without that change the browser would refuse the band. Only this page may use it. The page asks for the standard heart-rate service only, listens only (`test/band.test.mjs` forbids every write call and `getDevices`), asks the person to choose the band each time, and never stores or sends the band's name or address. A script that ran on the page (limit 42) could read the live readings while the page is open, as it could read the tokens.
53. **The page cannot know that the person is moving or that the band is the person's own.** A band sends no steps, so the engine treats every minute as rest (missing steps count as rest) and exercise raises heart rate, lowers variability and raises the index. The page asks the person to sit still and cannot check it. `MEASURED` is still a claim (limit 25): the page labels band readings `MEASURED`, but a person can also send `MEASURED` records for a band device through the API with any numbers.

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
