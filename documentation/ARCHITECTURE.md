# Architecture (Phase 3 backend core, Phase 5 database and API, Phase 4 AI engine and its connection to the backend, web screen)

This document describes what **exists today**. Things planned for later phases are marked *planned*.

## 1. Scope of this phase

| Built and tested | Not built yet |
|---|---|
| Phase 3: Java backend core: accounts, organisations, branches, departments, people, six roles, audit log | Frontend (Next.js), trained models, wearables (device apps), alerts |
| Phase 3: PostgreSQL schema with row-level security | TimescaleDB, Redis, MinIO |
| Phase 3: login, refresh-token rotation, password change, invitations | MFA, e-mail sending, password reset |
| Phase 5: all 16 tables of the specification, consent, devices, biometric summary ingestion (validated, paged, filtered), retention job, one error format, OpenAPI contract tests | Writers for baselines, recommendations, notifications and reports (the tables exist; their phases fill them) |
| OpenAPI description, health check | Kubernetes, CI pipeline, Prometheus/Grafana |
| Phase 4: AI engine, first version (section 8): a separate, stateless Python service with a transparent formula | Trained models, SHAP, MLflow |
| Phase 4, connection (section 8.1): the backend sends one person's own signals to the engine (two consents needed) and stores the checked result for that person only | No load test; the per-person limit lives in one instance's memory; stored results never expire by themselves; no baselines or recommendations are stored |

**What data exists.** The API stores **summaries** that a person or one of their devices sends: heart rate, HRV, respiration, skin temperature, EDA, steps, each labelled `MEASURED`, `USER_ENTERED`, `SIMULATED` or `UNAVAILABLE`. The backend computes no stress score itself: when the person asks, it sends their own summaries to the separate AI engine (section 8.1) and stores the answer for that person only. Nobody has connected a real wearable to this API yet (the tests send records they made up, labelled as such), and no role can read another person's data.

## 2. Style: modular monolith

One deployable Spring Boot application (Spring Boot 4.2.1, Java 21, Hibernate 7, Flyway, Spring Security 7). It is split into modules with one-way dependencies, and a build test (`ArchitectureTest`, ArchUnit) fails when someone breaks the rule:

```
shared  <-  audit  <-  orgs  <-  users  <-  auth
shared  <-  audit  <-  consent
shared  <-  audit  <-  devices
shared  <-  audit  <-  { consent, devices }  <-  biometrics
shared  <-  audit  <-  { consent, biometrics }  <-  analysis
```

An arrow means "may use". Nothing may point the other way, there are no cycles, controllers never touch repositories directly and never return database entities. The four wellness modules know nothing of organisations, people or sign-in, and those know nothing of them. `consent` and `devices` do not know each other; only `biometrics` uses both. `analysis` uses only `shared`, `audit`, `consent` and `biometrics` (it reads a person's own summaries through `biometrics`, never from a table), and no other module knows `analysis`; `ArchitectureTest` checks both. Only `analysis` may use the engine settings.

| Module | Holds |
|---|---|
| `shared` | configuration, tenant context, security helpers, error format, request id, paging |
| `audit` | append-only audit log: writing, reading, `GET /audit-logs` |
| `orgs` | organisations, branches, departments, platform operations on organisations |
| `users` | people, roles, invitations, activation, account state (lock, suspension) |
| `auth` | register, login, refresh, logout, change password, JWT, security filter chain, first-admin bootstrap |
| `consent` | a person's decisions per purpose, kept as an append-only log; `requireGranted` for other modules |
| `devices` | a person's own devices (register, rename, revoke) |
| `biometrics` | receiving, listing and expiring a person's summaries: ingestion rules, `RetentionService`, `RetentionJob` |
| `analysis` | the connection to the AI engine: `AnalysisService` (the flow), `AiEngineClient` (the only code that talks to the engine), `EngineAnswer` (checks every field of the answer), `PredictionStore`, and the three endpoints `/analyses` and `/predictions` |

A modular monolith was chosen over microservices on purpose: one team, one database, strong transactions and far fewer moving parts. The module rule keeps the option to split later.

## 3. A request, step by step

```
client
  -> RequestIdFilter          adds X-Request-Id (first filter, also on errors)
  -> RateLimitFilter          POST /api/v1/auth/** only: per client address and endpoint, fixed 1-minute window
  -> JWT check                HS256 only, issuer, expiry; then the person is loaded FROM THE DATABASE
  -> TenantContextFilter      puts the organisation AND the person into a thread-local TenantContext
  -> controller               @PreAuthorize on the permission of the role
  -> service                  explicit "org_id = my organisation" filter (first protection)
  -> TenantAwareDataSource    copies the context into PostgreSQL session settings on EVERY connection checkout
  -> PostgreSQL               row-level security policies read those settings (second protection)
```

Two independent protections guard tenant data: the service filter and the database policies. The tests break each one separately (see `TESTING.md`). From Phase 5 the same two protections also separate the **people inside one organisation**: the service asks for "my rows" (`user_id` of the signed-in person) and the database policy requires `user_id = app_user()` as well.

### Why the database loads the person on every request

The access token is only a signed proof of "this token was issued to person X of organisation Y". The **role, status and organisation state are read from the database on every request**. So a suspension, a role change, a suspended organisation or a password change takes effect on the next request, not after the token expires. The price is one small query per request.

## 4. Tenant isolation in layers

1. **Tenant = organisation.** Every person has exactly one organisation. Individuals get their own *personal* organisation, so one rule fits everybody.
2. **Application role.** The application connects as `stressguard_app`: not a superuser, owns no table, does not bypass row-level security. Migrations run as a different owner role.
3. **Row-level security** on all 16 tenant tables (7 from Phase 3, 9 from Phase 5), `ENABLE` and `FORCE`. A connection without a tenant context sees **no rows** (fail closed).
4. **Composite foreign keys** `(id, org_id)`: the database itself refuses a branch, department or person that points into another organisation.
5. **Column privileges.** `org_id`, `email`, `slug`, `type` and `created_at` cannot be updated by the application role at all, so a bug cannot move a row to another organisation.
6. **Service filters** repeat the organisation condition in code.
7. **Context is set before the transaction starts.** The connection is picked when a transaction begins, so the facades that need a context (`AuthService`, `AuditQueryService`, `PlatformOrganizationService`, `UserAccounts`, `UserActivationService`) are *not* transactional themselves and call small transactional beans inside `TenantContext.callAs(...)`.

### Personal data: one more wall inside the organisation (Phase 5)

Isolating organisations is not enough for heart-rate data: the administrator of a company must not read an employee's summaries either. So the tables of Phase 5 add a **sixth** per-connection setting, `app.user`, and their policies need `org_id = app_org() AND user_id = app_user()`. There is no policy for the Org Admin, HR, the Super Admin or the platform scope. A group view will only ever be *aggregates* (Phase 7), with a minimum group size and consent, and will be added as separate, narrow, tested paths - never by widening these policies.

`TenantContext` therefore carries the person (`forUser`), set by `TenantContextFilter` from the signed-in person, never from request data.

### The background job identity (Phase 5)

Expired summaries have to be rolled up for everybody, and no signed-in person exists at 03:30 at night. The retention job runs under `TenantContext.systemJob("RETENTION")`, which sets `app.job`. Three policies trust exactly that value, for two tables (`biometric_records`: read, delete; `biometric_daily_summaries`: read, insert, delete). Anybody who can create that context could read every person's raw summaries, so **only `RetentionService` may create it**; `ArchitectureTest` fails the build if any other class calls `systemJob` (mutation-checked).

### Platform scope (Super Admin)

`PlatformAccess` is the only request-time door to platform-wide reads. It requires the Super Admin role and enables the platform flag only for the duration of one call. The platform flag opens exactly: read and update of `organizations`, and read of `audit_logs`. It does **not** open people, branches, departments or tokens. To stop a misbehaving customer the platform suspends the whole organisation.

### Two narrow lookup windows (needed before anybody is signed in)

- `app.login_email`: during login, the user row with exactly that e-mail address is readable.
- `app.lookup_hash`: during refresh/logout/activation, the one token whose SHA-256 equals the hash is readable.

Both are set by server code from request data **only for the lookup**, are read-only policies, and reveal at most one row.

## 5. Technology versions (verified at build time)

Spring Boot 4.2.1, Spring Security 7.2.1, Hibernate 7.4.18, Flyway 12.11.0, PostgreSQL JDBC 42.7.15, springdoc 3.3.1, Jackson 3, ArchUnit 1.5.1, Testcontainers 2.0.5, Java 21 (Temurin 21.0.13.1), PostgreSQL 16 in tests and in the local compose file. The Phase 5 modules use Spring's `JdbcClient` (plain SQL) instead of JPA entities: the queries are short, set-based and easy to read next to the migrations, and the tests check every one against a real PostgreSQL.

## 6. Decisions taken (and why)

| Decision | Reason |
|---|---|
| Modular monolith, not microservices | Simplicity first; module rules enforce the seams |
| Row-level security as a second wall | A forgotten `WHERE org_id = ...` must not leak data |
| Roles read from the DB, not stored in the token | Instant effect of suspensions and role changes |
| Opaque refresh tokens, only the SHA-256 stored | A database leak does not reveal usable tokens |
| Argon2id (19 MiB, 2 passes, 1 lane) | OWASP minimum cost for Argon2id |
| Audit log append-only by trigger | Nobody, not even the database owner, can edit history through SQL without dropping the trigger |
| Flyway owns the schema, Hibernate only validates | The schema is reviewed SQL, not generated |
| ArchUnit enforces the module rules in the build | One small test library is enough for "one-way dependencies, no cycles, no controller touches a repository" |
| Settings are validated **before** the database is migrated (Phase 5) | In Phase 3 a missing or too-short JWT secret stopped the application, but only after Flyway had already created tables. `SettingsBeforeMigrations` makes the migration wait for the validated settings. `StartOrderTest` starts the real application and checks that a bad setting leaves an empty database (mutation-checked) |
| Summaries, not streams; one transaction per request | A device sends one summary per window. A request is stored completely or not at all, so a sender can safely retry |
| Duplicates are skipped, first write wins | A retry must not change history. The natural key `(person, device, window start)` is unique in the database |
| Four source labels, enforced in the database | Measured, simulated, typed-in and missing data must never be confused, even by a future bug |
| Tables without a writer get policies and `SELECT` only | No dummy endpoints, no fake data. The phase that writes a table adds the privilege and its tests. `stress_predictions` got its privilege (`INSERT`, `DELETE`, no `UPDATE`) in `V7`, with the connection |
| Two consents for an analysis: `BIOMETRIC_PROCESSING` and a new, separate `STRESS_ANALYSIS` | Storing summaries and sending them to another service are two different things for the person. Each can be withdrawn alone; both are checked before anything is sent |
| A third, unrelated consent for the sleep and mood check-in: `WELLNESS_CHECKIN` (V9) | The typed-in notes are not body signals and are never sent to the engine, so they must not ride on the other two. The `checkin` module knows only the shared code, the audit log and the consent module (`ArchitectureTest`); it never touches readings or the analysis |
| Only signals leave the backend | The request holds times, the source label and the numbers. No name, e-mail, id of the person, the company, the device or a stored row. The engine cannot tell whose data it is. `AiEngineClientTest` and `AnalysisApiTest` read what was really sent |
| No database connection is held while the engine works | One short read transaction (consent and summaries), then the call with no transaction open, then one short write transaction. A slow or hanging engine cannot use up the connection pool. A test reads the pool during the call and finds it empty |
| The engine's answer is checked, not trusted | Status, model, level, source label, ranges (index 0 to 100, confidence 0 to 1), window, explanation and the clinical claim are all checked. The model must be registered and `ACTIVE` in `model_versions` and must make the same clinical claim as the registry. A failed check is an error (502) and **nothing is stored** |
| Real and demo data are never sent together | The person asks for `MEASURED` (real readings and typed-in values) or `SIMULATED` (demo readings). The answer must carry the same family, or it is refused |
| Failures are errors, never invented results | Engine unreachable or slow: 503. Engine refuses or answers nonsense: 502. Not set up: 503. Not enough data: 200 `INSUFFICIENT_DATA` with reasons and no number |

## 7. What this architecture does not claim

- It has **not been load-tested**, so there is no statement about how many users it serves. The ingestion endpoint (up to 1000 records per request, one transaction) and the retention statement have only been run on test-sized data.
- It runs as **one instance**. The rate limiters (sign-in, and the per-person limit of the analysis) keep their counters in that instance's memory; running several instances needs a shared store (Redis, planned).
- **The analysis path has not been load-tested** either: one request at a time was measured, nothing about many people at once. Results a person stored **never expire by themselves**; only the person's own delete-all removes them.
- It is **not a medical device**. Nothing here diagnoses anything or supports employment decisions.

## 8. AI engine (Phase 4, first version)

A **separate Python service** (`ai-engine/`), not a module of the Java application.

```
person --POST /analyses--> Java backend --- signals of ONE person, only with two consents, over HTTPS --->  AI engine  (stateless)
                           Java backend <--- index, explanation, anomalies, trend, recommendations ------  AI engine
                           Java backend --- stores the checked result, for that person only ---> PostgreSQL (stress_predictions)
```

| Decision | Reason |
|---|---|
| Separate service in Python, stateless | The data science ecosystem is Python. The engine holds no data, reads no database and writes no file, so it can be restarted, copied or removed without loss, and it cannot leak what it never stores. The backend stays the only owner of personal data, consent checks and row-level security |
| The caller sends the records | The engine cannot check consent. The backend checks both consents before it sends anything (section 8.1) |
| Same field names and ranges as the backend API | Rows pass through unchanged; `id`, `deviceId` and `receivedAt` are accepted and ignored |
| A fixed, transparent formula first, not a trained model | There is no labelled data of real people. A model trained on made-up data would look clever and prove nothing. The formula has an exact explanation, needs no training and says "not enough data" instead of guessing |
| `INSUFFICIENT_DATA` is a normal answer (HTTP 200, `prediction: null`, reasons) | A missing number must never be filled with an invented one |
| One shared API key (`X-Api-Key`), fail closed | Simple service-to-service protection. It is **not** per-user authentication, and the key is shared by every caller. Without a configured key the endpoint answers 503 |
| Measured values never in logs or error messages | Biometric data is private by default |

Method, limits and checks: `ai-engine/README.md` and `ai-engine/docs/MODEL_CARD.md`.

### 8.1 The connection (2026-12-26)

`POST /api/v1/analyses` runs these steps (`AnalysisService`). A failure at any step ends the request and **nothing is stored**:

1. The person comes from the sign-in (never from the request). The per-person limit is checked (default 6 a minute, `429 ANALYSIS_RATE_LIMITED`). If the engine address or key is not set: `503 ANALYSIS_NOT_CONFIGURED`.
2. **Short read transaction:** both consents must be effective (`403 CONSENT_REQUIRED` names the missing one). The person's own summaries of the chosen family in the 28 days before `asOf` are read, at most `max-records` of them (default 12,000, about 2.8 MB); if there are more, the **newest** are kept and the answer says `historyTruncated: true`. No summaries at all: `200 INSUFFICIENT_DATA` / `NO_RECORDS` and the engine is **not called**.
3. **No transaction open:** the call to the engine (`AiEngineClient`): HTTPS only (plain HTTP is accepted for `localhost` only), the key in the `X-Api-Key` header, never followed to another address (redirects are refused), the answer capped at 2 MB, connect time-out 3 s and read time-out 30 s by default, no retry. The body holds only: time, source label, window length and the signal values. The engine's error text is never passed on or logged.
4. `EngineAnswer` checks the answer (see the decision table above).
5. **Short write transaction:** the model name and version must be registered and `ACTIVE`; the result is inserted into `stress_predictions` (`INSERT` only) and one audit event is written. The audit event holds the data family, the status, the number of records sent and the model name: **never the index, the level or the confidence**.

What is stored: the index, level, confidence, data family, number of records, window, the engine's explanation and the model id. What is **not** stored: the summaries sent (they are already stored), baselines (`user_baselines` stays empty: the engine uses the median and the median absolute deviation, the table has mean and standard deviation, so storing them there would mislabel them) and recommendations (`wellness_recommendations` stays empty: there is no endpoint to read or dismiss them; they are returned in the answer only). A person reads their results with `GET /predictions` and deletes all of them with `DELETE /predictions`; withdrawing `STRESS_ANALYSIS` stops new analyses but keeps the stored results until the person deletes them.

Settings (all start with `STRESSGUARD_`, see `.env.example` and `DEPLOYMENT.md` section 8): `AI_ENGINE_URL`, `AI_ENGINE_API_KEY`, `AI_ENGINE_CONNECT_TIMEOUT`, `AI_ENGINE_READ_TIMEOUT`, `AI_ENGINE_MAX_RECORDS`, `ANALYSIS_REQUESTS_PER_MINUTE`. The application refuses to start with a key but no address, an address but no key, a key shorter than 32 characters, an `http://` address that is not `localhost`, or credentials, a query or a fragment inside the address.

## 9. Web screen (2026-12-27)

A small website in `web/` (plain HTML, CSS and JavaScript modules; no build step, no packages). It is **a test client for the API, not the Next.js dashboard of the master plan**.

```
browser --- static files (HTML, CSS, JS) ---> Vercel project "stressguard-web"   (no server code)
browser --- HTTPS + bearer token, CORS ----> Vercel project "stressguard-api"   (the Java backend)
```

| Decision | Reason |
|---|---|
| No framework, no build, no packages | Nothing to download or to go out of date; the files that were tested are the files that are served; a reviewer can read all of it (about 1,800 lines). A real dashboard (Phase 2 of the plan) can replace it later without touching the backend |
| The page talks only to the backend, and the address comes only from `config.js` | A link must not be able to point the page at another server; the content policy (`connect-src`) enforces it in the browser |
| Tokens in `sessionStorage`, bearer header, `credentials: "omit"` | The backend has no cookies. This is simple and ends with the tab, but is readable by a script on the page (SECURITY.md item 42) |
| One token renewal at a time, one retry | Refresh tokens work once; two parallel calls must not both renew (the second would look like a replay and end the session). Tested |
| Every text from the server is a text node | No HTML from the server can run as code; `web/js/dom.js` has no way to create HTML from a string |
| State is read back from the server | The three steps (consent, data, analyse) show what the server says, not what the page remembers; a reload or a second tab cannot show a wrong state |
| The page makes only `SIMULATED` data | It has no device and no real readings; the real-readings option is disabled while none exist. Nothing the page shows as `MEASURED` can come from the page |
| No clever fallbacks | A failed analysis shows the error and stores nothing; "not enough data" shows its reasons; nothing is invented |
| Real readings come from the browser's Web Bluetooth, summarised **in the page** into one-minute records | The backend already takes summaries (`POST /biometrics`), so it did not change. The page reads only the standard heart-rate service, cuts the stream into UTC clock minutes (a retry of a minute is a duplicate, never a second record), skips thin minutes instead of filling them, and leaves out every signal the band does not report. No native Android project is needed: Chrome on Android has Web Bluetooth. Raw beat gaps are used for the minute's variability and then thrown away; they are never stored |
| Installable as an app by a manifest and a small service worker, not by a native Android project | A phone can put the page on the home screen with no store, no signing key and no second code base. The worker stores only the page's own files (network first) and never sees a call to the backend, so it cannot hold a token or a result. It gives an icon, a full-screen window and a start without a network; it does **not** make the app work offline |
| The server light follows every call, and a short outage does not sign anyone out | The light at the top is set by the answer (or silence) of the last call, not only by the check at page load, so it cannot say "Server ready" while the server is gone. If the server cannot be reached when the page restores a session, the stored session is kept and the page says why; only a real "no" from the server ends it |

Layout: one column on a phone, steps on the left and the result on the right from 940 px. Colours and focus rings are tested (contrast computed from the style sheet). The dial, the signal bars and the trend chart are drawn as SVG by `js/format.js` (the geometry is unit-tested) and `js/views.js`.

Not claimed: it has not been tested in other browsers than the built-in one, on real phones, with a screen reader or with an automated accessibility tool; it has not been load-tested (it is static files, but nobody measured it).
