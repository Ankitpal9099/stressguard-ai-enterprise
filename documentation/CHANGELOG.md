# Changelog

Format: newest first. Version numbers are placeholders until the first release.

## 0.1.0-SNAPSHOT - Phase 3: backend core (2026-12-25)

First code of the new platform. Nothing here has been committed to a remote repository, deployed or released.

### Added

- **Backend** (Spring Boot 4.2.1, Java 21): modules `shared`, `audit`, `orgs`, `users`, `auth`; 32 REST endpoints under `/api/v1`; OpenAPI description; health check.
- **Accounts and sessions**: register (individual or company), login, refresh-token rotation with theft detection, logout, change password, invitation and activation.
- **Organisations**: companies, personal spaces for individuals, the platform organisation; branches and departments; suspension and reactivation of an organisation by the platform.
- **People and roles**: six roles with a database-backed permission table; rules for who may give which role; last-admin protection; suspension takes effect immediately.
- **Audit log**: append-only (database trigger), organisation view and platform view.
- **Database**: three Flyway migrations (10 tables), row-level security on all tenant tables, composite foreign keys, least-privilege grants for the application role.
- **Tests**: 134 automated tests (unit, architecture, database-level, API-level) run against a real PostgreSQL 16 through Testcontainers.
- **Local environment**: `docker-compose.yml` with PostgreSQL, role-creation script, `.env.example`.
- **Documentation**: README and the nine documents in `documentation/`.

### Fixed during the first full test run (found by the new tests)

- **Refresh-token theft alarm was raised twice for one incident.** When the real owner presented a token that the first alarm had already revoked, the code raised a second `REFRESH_REUSE_DETECTED`. Now a token that was already *used* raises the alarm; a token that is only *revoked* (logout, password change, suspension, earlier alarm) is refused quietly. *(a defect in the code, fixed in the code)*
- Three test expectations were wrong and were corrected, not the code: a search for `_` matched people legitimately called `HR_MANAGER ...`; an access token sent as a refresh token is refused with 400 (too long) instead of 401; and the audit-log check now proves that a foreign id may appear only inside the echoed path of an `ACCESS_DENIED` event.

### Known limits

See `SECURITY.md`, section 3. In short: no e-mail module, no password reset, no MFA, single instance only, no load test.

### Not part of this phase

Frontend, AI engine, wearables, stress analytics, alerts, consent, TimescaleDB, Redis, MinIO, Docker image of the backend, Kubernetes, CI, monitoring.
