# Architecture (Phase 3: backend core)

This document describes what **exists today**. Things planned for later phases are marked *planned*.

## 1. Scope of this phase

| Built and tested (Phase 3) | Not built yet |
|---|---|
| Java backend core: accounts, organisations, branches, departments, people, six roles, audit log | Frontend (Next.js), AI engine (Python), wearables, stress analytics, alerts |
| PostgreSQL schema with row-level security | TimescaleDB, Redis, MinIO |
| Login, refresh-token rotation, password change, invitations | MFA, e-mail sending, password reset, consent screens |
| OpenAPI description, health check | Docker image of the backend, Kubernetes, CI pipeline, Prometheus/Grafana |

**This API holds no health or stress data.** No role can read an individual's biometric data, because that data does not exist in the system yet.

## 2. Style: modular monolith

One deployable Spring Boot application (Spring Boot 4.2.1, Java 21, Hibernate 7, Flyway, Spring Security 7). It is split into modules with one-way dependencies, and a build test (`ArchitectureTest`, ArchUnit) fails when someone breaks the rule:

```
shared  <-  audit  <-  orgs  <-  users  <-  auth
```

An arrow means "may use". Nothing may point the other way, there are no cycles, controllers never touch repositories directly and never return database entities.

| Module | Holds |
|---|---|
| `shared` | configuration, tenant context, security helpers, error format, request id, paging |
| `audit` | append-only audit log: writing, reading, `GET /audit-logs` |
| `orgs` | organisations, branches, departments, platform operations on organisations |
| `users` | people, roles, invitations, activation, account state (lock, suspension) |
| `auth` | register, login, refresh, logout, change password, JWT, security filter chain, first-admin bootstrap |

A modular monolith was chosen over microservices on purpose: one team, one database, strong transactions and far fewer moving parts. The module rule keeps the option to split later.

## 3. A request, step by step

```
client
  -> RequestIdFilter          adds X-Request-Id (first filter, also on errors)
  -> RateLimitFilter          POST /api/v1/auth/** only: per client address and endpoint, fixed 1-minute window
  -> JWT check                HS256 only, issuer, expiry; then the person is loaded FROM THE DATABASE
  -> TenantContextFilter      puts the organisation of the person into a thread-local TenantContext
  -> controller               @PreAuthorize on the permission of the role
  -> service                  explicit "org_id = my organisation" filter (first protection)
  -> TenantAwareDataSource    copies the context into PostgreSQL session settings on EVERY connection checkout
  -> PostgreSQL               row-level security policies read those settings (second protection)
```

Two independent protections guard tenant data: the service filter and the database policies. The tests break each one separately (see `TESTING.md`).

### Why the database loads the person on every request

The access token is only a signed proof of "this token was issued to person X of organisation Y". The **role, status and organisation state are read from the database on every request**. So a suspension, a role change, a suspended organisation or a password change takes effect on the next request, not after the token expires. The price is one small query per request.

## 4. Tenant isolation in layers

1. **Tenant = organisation.** Every person has exactly one organisation. Individuals get their own *personal* organisation, so one rule fits everybody.
2. **Application role.** The application connects as `stressguard_app`: not a superuser, owns no table, does not bypass row-level security. Migrations run as a different owner role.
3. **Row-level security** on all seven tenant tables, `ENABLE` and `FORCE`. A connection without a tenant context sees **no rows** (fail closed).
4. **Composite foreign keys** `(id, org_id)`: the database itself refuses a branch, department or person that points into another organisation.
5. **Column privileges.** `org_id`, `email`, `slug`, `type` and `created_at` cannot be updated by the application role at all, so a bug cannot move a row to another organisation.
6. **Service filters** repeat the organisation condition in code.
7. **Context is set before the transaction starts.** The connection is picked when a transaction begins, so the facades that need a context (`AuthService`, `AuditQueryService`, `PlatformOrganizationService`, `UserAccounts`, `UserActivationService`) are *not* transactional themselves and call small transactional beans inside `TenantContext.callAs(...)`.

### Platform scope (Super Admin)

`PlatformAccess` is the only request-time door to platform-wide reads. It requires the Super Admin role and enables the platform flag only for the duration of one call. The platform flag opens exactly: read and update of `organizations`, and read of `audit_logs`. It does **not** open people, branches, departments or tokens. To stop a misbehaving customer the platform suspends the whole organisation.

### Two narrow lookup windows (needed before anybody is signed in)

- `app.login_email`: during login, the user row with exactly that e-mail address is readable.
- `app.lookup_hash`: during refresh/logout/activation, the one token whose SHA-256 equals the hash is readable.

Both are set by server code from request data **only for the lookup**, are read-only policies, and reveal at most one row.

## 5. Technology versions (verified at build time)

Spring Boot 4.2.1, Spring Security 7.2.1, Hibernate 7.4.18, Flyway 12.11.0, PostgreSQL JDBC 42.7.15, springdoc 3.3.1, Jackson 3, ArchUnit 1.5.1, Testcontainers 2.0.5, Java 21 (Temurin 21.0.13.1), PostgreSQL 16 in tests and in the local compose file.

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

## 7. What this architecture does not claim

- It has **not been load-tested**, so there is no statement about how many users it serves.
- It runs as **one instance**. The rate limiter keeps its counters in that instance's memory; running several instances needs a shared store (Redis, planned).
- It is **not a medical device**. Nothing here diagnoses anything or supports employment decisions.
