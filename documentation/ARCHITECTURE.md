# Architecture (Phase 3 backend core, Phase 5 database and API, Phase 4 AI engine)

This document describes what **exists today**. Things planned for later phases are marked *planned*.

## 1. Scope of this phase

| Built and tested | Not built yet |
|---|---|
| Phase 3: Java backend core: accounts, organisations, branches, departments, people, six roles, audit log | Frontend (Next.js), trained models, wearables (device apps), stress analytics in the backend, alerts |
| Phase 3: PostgreSQL schema with row-level security | TimescaleDB, Redis, MinIO |
| Phase 3: login, refresh-token rotation, password change, invitations | MFA, e-mail sending, password reset |
| Phase 5: all 16 tables of the specification, consent, devices, biometric summary ingestion (validated, paged, filtered), retention job, one error format, OpenAPI contract tests | Writers for predictions, baselines, recommendations, notifications, reports and model versions (the tables exist; their phases fill them) |
| OpenAPI description, health check | Kubernetes, CI pipeline, Prometheus/Grafana |
| Phase 4: AI engine, first version (section 8): a separate, stateless Python service with a transparent formula | Connection to the backend (the backend does not call it, nothing is stored), trained models, SHAP, MLflow |

**What data exists.** The API stores **summaries** that a person or one of their devices sends: heart rate, HRV, respiration, skin temperature, EDA, steps, each labelled `MEASURED`, `USER_ENTERED`, `SIMULATED` or `UNAVAILABLE`. The backend computes no stress score; the separate AI engine can (section 8) but is not connected to it yet. Nobody has connected a real wearable to this API yet (the tests send records they made up, labelled as such), and no role can read another person's data.

## 2. Style: modular monolith

One deployable Spring Boot application (Spring Boot 4.2.1, Java 21, Hibernate 7, Flyway, Spring Security 7). It is split into modules with one-way dependencies, and a build test (`ArchitectureTest`, ArchUnit) fails when someone breaks the rule:

```
shared  <-  audit  <-  orgs  <-  users  <-  auth
shared  <-  audit  <-  consent
shared  <-  audit  <-  devices
shared  <-  audit  <-  { consent, devices }  <-  biometrics
```

An arrow means "may use". Nothing may point the other way, there are no cycles, controllers never touch repositories directly and never return database entities. The three wellness modules know nothing of organisations, people or sign-in, and those know nothing of them. `consent` and `devices` do not know each other; only `biometrics` uses both.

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
| Tables without a writer get policies and `SELECT` only | No dummy endpoints, no fake data. The phase that writes a table adds the privilege and its tests |

## 7. What this architecture does not claim

- It has **not been load-tested**, so there is no statement about how many users it serves. The ingestion endpoint (up to 1000 records per request, one transaction) and the retention statement have only been run on test-sized data.
- It runs as **one instance**. The rate limiter keeps its counters in that instance's memory; running several instances needs a shared store (Redis, planned).
- It is **not a medical device**. Nothing here diagnoses anything or supports employment decisions.

## 8. AI engine (Phase 4, first version)

A **separate Python service** (`ai-engine/`), not a module of the Java application.

```
(later)  Java backend  --- records of ONE person, only with consent --->  AI engine  (stateless)
         Java backend  <--- index, explanation, anomalies, trend -------  AI engine
         Java backend  --- would store the result (migration + writers not built) ---> PostgreSQL
```

| Decision | Reason |
|---|---|
| Separate service in Python, stateless | The data science ecosystem is Python. The engine holds no data, reads no database and writes no file, so it can be restarted, copied or removed without loss, and it cannot leak what it never stores. The backend stays the only owner of personal data, consent checks and row-level security |
| The caller sends the records | The engine cannot check consent. The backend must send a person's records only when `BIOMETRIC_PROCESSING` consent is active (not built yet) |
| Same field names and ranges as the backend API | Rows pass through unchanged; `id`, `deviceId` and `receivedAt` are accepted and ignored |
| A fixed, transparent formula first, not a trained model | There is no labelled data of real people. A model trained on made-up data would look clever and prove nothing. The formula has an exact explanation, needs no training and says "not enough data" instead of guessing |
| `INSUFFICIENT_DATA` is a normal answer (HTTP 200, `prediction: null`, reasons) | A missing number must never be filled with an invented one |
| One shared API key (`X-Api-Key`), fail closed | Simple service-to-service protection. It is **not** per-user authentication, and the key is shared by every caller. Without a configured key the endpoint answers 503 |
| Measured values never in logs or error messages | Biometric data is private by default |

Method, limits and checks: `ai-engine/README.md` and `ai-engine/docs/MODEL_CARD.md`. The tables `stress_predictions`, `user_baselines` and `model_versions` stay empty: the migration that would give the application role `INSERT` on them, the writers and the client are the next step, not done.
