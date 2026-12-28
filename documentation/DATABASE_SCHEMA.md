# Database schema (Phase 3, Phase 5 and the connection of the AI engine)

PostgreSQL 16. The schema is owned by Flyway migrations in `backend/src/main/resources/db/migration`. Hibernate only *validates* it (`ddl-auto=validate`). Never edit an applied migration; add a new one.

| Migration | Content |
|---|---|
| `V1__core_schema.sql` | tables, keys, constraints, audit triggers |
| `V2__row_level_security.sql` | helper functions, row-level security, privileges of the application role |
| `V3__roles_and_permissions.sql` | the six roles, 16 permissions, and their mapping |
| `V4__wellness_schema.sql` | the nine remaining tables of the specification, plus one helper table (daily summaries) |
| `V5__wellness_row_level_security.sql` | per-person row-level security, the retention-job exception, privileges |
| `V6__wellness_permissions.sql` | four permissions for a person's own consent, devices and summaries |
| `V7__ai_engine_connection.sql` | the third consent purpose `STRESS_ANALYSIS`, three permissions (`ANALYSIS_RUN_OWN`, `PREDICTION_READ_OWN`, `PREDICTION_DELETE_OWN`) for the five roles that are people, the model card of the engine as one row of `model_versions`, and `INSERT`, `DELETE` on `stress_predictions` for the application role (no `UPDATE`) |
| `V8__account_erasure.sql` | the function `erase_person(uuid)` (see below), the narrow `DELETE` policies it needs and the flag `app.erasing` |
| `V9__wellness_checkins.sql` | the fourth consent purpose `WELLNESS_CHECKIN`, three permissions (`CHECKIN_WRITE_OWN`, `CHECKIN_READ_OWN`, `CHECKIN_DELETE_OWN`) for the five roles that are people (never the Super Admin), the table `wellness_checkins` (a person's own daily sleep and mood notes, typed in), its row-level security and privileges, and `erase_person` re-created with that table in it |

**All 16 tables of the specification exist** (section 12 of the master prompt). `MigrationTest` checks this by name against an empty database. Three more tables exist besides them: `role_permissions` (the link table between roles and permissions), `refresh_tokens` and `one_time_tokens` (sign-in), and the Phase 5 helper `biometric_daily_summaries`.

| # | Specified table | Migration | Written by the application today? |
|--:|---|---|---|
| 1 | `users` | V1 | yes |
| 2 | `organizations` | V1 | yes |
| 3 | `branches` | V1 | yes |
| 4 | `departments` | V1 | yes |
| 5 | `roles` | V1, V3 | no (reference data) |
| 6 | `permissions` | V1, V3 | no (reference data) |
| 7 | `devices` | V4 | yes (Phase 5) |
| 8 | `biometric_records` | V4 | yes (Phase 5) |
| 9 | `stress_predictions` | V4, V7 | **yes** (V7: the analysis inserts a person's own result; the person deletes their own) |
| 10 | `user_baselines` | V4 | **no** - the engine uses median and MAD, the table has mean and standard deviation: storing one in the other would mislabel it |
| 11 | `wellness_recommendations` | V4 | **no** - Phase 6 |
| 12 | `notifications` | V4 | **no** - Phase 6 |
| 13 | `reports` | V4 | **no** - Phase 7 |
| 14 | `audit_logs` | V1 | yes |
| 15 | `consent_records` | V4 | yes (Phase 5) |
| 16 | `model_versions` | V4, V7 | one row inserted **by the migration V7** (the engine's model card). The application only reads it |

The tables nothing writes yet are real, constrained and protected (policies, foreign keys, indexes, tests), but the application role has only `SELECT` on them. The migration of the phase that starts writing a table adds the privilege together with its tests. There is no endpoint and no dummy data for them, on purpose.

## Entity-relationship diagram

Only the key columns are shown. Every arrow is a real foreign key. Links between tenant tables are *composite* (see "Constraints"), which the diagram cannot show.

```mermaid
erDiagram
    organizations ||--o{ branches : has
    organizations ||--o{ departments : has
    organizations ||--o{ users : has
    branches |o--o{ departments : "optional"
    branches |o--o{ users : "optional"
    departments |o--o{ users : "optional"
    roles ||--o{ users : "role_code"
    roles ||--o{ role_permissions : grants
    permissions ||--o{ role_permissions : "granted by"
    users ||--o{ refresh_tokens : signs_in
    users ||--o{ one_time_tokens : activates
    organizations |o--o{ audit_logs : "org_id, optional"
    users ||--o{ devices : owns
    users ||--o{ consent_records : decides
    users ||--o{ biometric_records : "is measured"
    devices |o--o{ biometric_records : "sent by"
    users ||--o{ biometric_daily_summaries : "rolled up for"
    model_versions ||--o{ stress_predictions : "made by"
    users ||--o{ stress_predictions : "is about"
    users ||--o{ user_baselines : has
    users ||--o{ wellness_recommendations : receives
    stress_predictions |o--o{ wellness_recommendations : "based on"
    users ||--o{ notifications : receives
    users ||--o{ reports : requests
    branches |o--o{ reports : "scope"
    departments |o--o{ reports : "scope"

    organizations {
        uuid id PK
        varchar type "PLATFORM, COMPANY, PERSONAL"
        varchar status "ACTIVE, SUSPENDED"
    }
    users {
        uuid id PK
        uuid org_id FK
        varchar email "unique, lower-case"
        varchar role_code FK
        varchar status
    }
    devices {
        uuid id PK
        uuid org_id FK
        uuid user_id FK
        varchar device_type "BLE_HEART_RATE_BAND, SMARTWATCH, SMARTPHONE, SIMULATOR"
        varchar status "ACTIVE, REVOKED"
    }
    consent_records {
        bigint id PK
        uuid user_id FK
        varchar purpose "BIOMETRIC_PROCESSING, STRESS_ANALYSIS, AGGREGATE_SHARING"
        boolean granted
        varchar policy_version
    }
    biometric_records {
        uuid id PK
        uuid user_id FK
        uuid device_id FK "empty for USER_ENTERED"
        varchar source "MEASURED, USER_ENTERED, SIMULATED, UNAVAILABLE"
        timestamptz recorded_at "start of the window"
    }
    biometric_daily_summaries {
        uuid id PK
        uuid user_id FK
        date day "UTC"
        varchar source
        int sample_count
    }
    model_versions {
        uuid id PK
        varchar name
        varchar version
        varchar status "CANDIDATE, ACTIVE, RETIRED"
        boolean clinically_validated
    }
    stress_predictions {
        uuid id PK
        uuid user_id FK
        uuid model_version_id FK
        numeric stress_index "0 to 100, a wellness indicator"
        varchar data_basis "MEASURED, USER_ENTERED, SIMULATED, MIXED"
    }
    user_baselines {
        uuid id PK
        uuid user_id FK
        varchar metric
    }
    wellness_recommendations {
        uuid id PK
        uuid user_id FK
        uuid prediction_id FK
        varchar origin "RULE_BASED, MODEL, MANUAL"
    }
    notifications {
        uuid id PK
        uuid user_id FK
        varchar channel
    }
    reports {
        uuid id PK
        uuid requested_by FK
        varchar report_type "PERSONAL_SUMMARY, TEAM_AGGREGATE, ORG_AGGREGATE"
    }
    audit_logs {
        bigint id PK
        uuid org_id FK "empty before anybody is known"
        uuid actor_user_id "no foreign key"
        varchar action
    }
```

## Tables

All primary keys are `uuid` (the audit log and the consent log use a `bigint` identity). All times are `timestamptz`.

### Reference data (not tenant data, read-only for the application)

| Table | Purpose |
|---|---|
| `roles` | `SUPER_ADMIN`, `ORG_ADMIN`, `BRANCH_MANAGER`, `HR_MANAGER`, `EMPLOYEE`, `INDIVIDUAL` |
| `permissions` | 20 permission codes (for example `USER_CREATE`, `AUDIT_READ_ORG`, `BIOMETRIC_WRITE_OWN`) |
| `role_permissions` | which role has which permission |
| `model_versions` | one row per trained model with its model card: algorithm, intended use, training data, metrics, limitations, `clinically_validated` (only allowed with a `validation_reference`), at most one `ACTIVE` version per model name. No personal data, so no `org_id`. Since V7 it holds one row, `personal-baseline-deviation` 1.0.0, algorithm `ROBUST_Z_WEIGHTED`, `ACTIVE`, `clinically_validated = false`, metrics `accuracy: not measured`. The application only reads it; a new model version is a new migration |

### Tenant tables of Phase 3 (all have row-level security, enabled and forced)

| Table | Key columns and rules |
|---|---|
| `organizations` | `type` PLATFORM / COMPANY / PERSONAL; `status` ACTIVE / SUSPENDED; unique `slug`; optimistic `version` |
| `branches` | `org_id`; unique name per organisation, case-insensitive (`org_id, lower(name)`); `active` |
| `departments` | `org_id`; optional `branch_id`; unique name per organisation, case-insensitive |
| `users` | `org_id`; `email` unique **across the whole platform**, stored lower-case (check constraint); `role_code`; `status` INVITED / ACTIVE / SUSPENDED; `password_hash` (Argon2id); `failed_login_count`, `locked_until`, `password_changed_at`; `branch_id`, `department_id` |
| `refresh_tokens` | `token_hash` (SHA-256, unique) - **the token itself is never stored**; `family_id` (one login session); `expires_at`; `family_expires_at` (hard end of the session); `used_at`, `revoked_at`, `replaced_by` |
| `one_time_tokens` | activation tokens now, password reset later; `token_hash` unique; `expires_at`; `used_at` |
| `audit_logs` | `org_id` (null for events before anyone is known), `actor_user_id` (no foreign key on purpose, so history can survive the removal of a person), `action`, `entity_type`, `entity_id`, `outcome` SUCCESS / FAILURE, `ip`, `user_agent`, `details` jsonb |

### Tenant tables of Phase 5 (data of ONE PERSON: `org_id` and `user_id` on every row)

| Table | Key columns and rules |
|---|---|
| `devices` | `device_type` BLE_HEART_RATE_BAND / SMARTWATCH / SMARTPHONE / SIMULATOR; `status` ACTIVE / REVOKED (`revoked_at` set exactly when revoked); `last_seen_at`; an active device name is unique per person, case-insensitive, and a revoked device frees its name |
| `consent_records` | **append-only**. One row per decision: `purpose`, `granted`, `policy_version`, `ip`. The newest row per person and purpose is the current state. Triggers refuse UPDATE, DELETE and TRUNCATE for every role, the owner included |
| `biometric_records` | One row = one **summary** of one window (`recorded_at` is the start, `window_seconds` 1 to 3600, normally 60). Every measure may be empty, because devices differ: heart rate, HRV (RMSSD), respiration rate, skin temperature, EDA, steps; plus `quality_score` and `received_at`. `source` says where it came from (see below) |
| `biometric_daily_summaries` | What remains of a day after the raw rows expired: one row per person, UTC day and source (`sample_count`, averages, heart-rate min and max, steps total). Never mixes sources. Written and expired only by the retention job |
| `stress_predictions` | `stress_index` 0 to 100 (a **wellness indicator, not a medical measurement**), `level` LOW / MODERATE / HIGH, `confidence`, `data_basis` MEASURED / USER_ENTERED / SIMULATED / MIXED, `model_version_id`, `explanation` jsonb. Written since V7 by the analysis, one row per analysis that produced a number (never for `INSUFFICIENT_DATA`); a row is never edited. The person lists and deletes their own |
| `wellness_checkins` (V9, not one of the 16 specified tables) | One row per person and day (`UNIQUE (user_id, day)`): `sleep_hours` 0 to 24, `sleep_quality` 1 to 5, `mood` 1 to 5, all three optional but **at least one must be set** (CHECK). `source` is `USER_ENTERED` and a CHECK allows nothing else: the person typed these in, nothing measured them, and the stress analysis never reads them. `version`, `created_at`, `updated_at`. Written by the check-in endpoints |
| `user_baselines` | one row per person and metric (mean, standard deviation, sample count, window). Empty: nothing writes it yet |
| `wellness_recommendations` | `category` (BREATHING, BREAK, MOVEMENT, SLEEP, HYDRATION, SOCIAL, OTHER), `title`, `body`, `origin` RULE_BASED / MODEL / MANUAL, optional link to the prediction it is based on, `status`. Empty until Phase 6 |
| `notifications` | `type`, `title`, `body`, `channel` IN_APP / EMAIL / PUSH, `status` UNREAD / READ / DISMISSED. The text must never contain a biometric value (a rule for the code that will write it; the database does not check it). Empty until Phase 6 |
| `reports` | `requested_by`, type PERSONAL_SUMMARY / TEAM_AGGREGATE / ORG_AGGREGATE, optional branch or department scope, period, `group_size`, `result` jsonb. Empty until Phase 7 |

### How the data says what it is (`biometric_records.source`)

| Source | Meaning | Rules enforced **by the database** |
|---|---|---|
| `MEASURED` | a real device measured it | needs a device that is **not** a SIMULATOR; needs `quality_score`; at least one value |
| `SIMULATED` | demo data from a SIMULATOR device | needs a device that **is** a SIMULATOR; needs `quality_score`; at least one value |
| `USER_ENTERED` | the person typed it in | **no** device; at least one value |
| `UNAVAILABLE` | a gap, recorded as a gap | no values at all, no quality score |

Nothing is ever invented to fill a gap, and simulated data cannot be stored as measured data, whatever the application does (trigger `biometric_records_source_matches_device`, tested in `PersonalDataSecurityTest`). The same four words travel through the API, the daily summaries and, later, the predictions (`data_basis`).

### Constraints that protect data

- Composite foreign keys `(id, org_id)` from users, departments and tokens to branches, departments and users, and **`(x_id, user_id)` pairs in Phase 5**: a record can only point at a device of the same person, a recommendation only at a prediction of the same person. A row can never reference another organisation's or another person's row (tested directly in `DatabaseSecurityTest` and `PersonalDataSecurityTest`).
- Value ranges as `CHECK` constraints (heart rate 20 to 250, HRV 0 to 500 ms, respiration 2 to 80, skin temperature 20 to 45 degrees C, EDA 0 to 200 microsiemens, steps 0 to 20000, quality 0 to 1). The application validates the same ranges first and says which field is wrong; the database is the second line.
- Idempotent ingestion: `UNIQUE NULLS NOT DISTINCT (user_id, device_id, recorded_at)` (`biometric_records_natural_key`). The same window can only be stored once; typed-in values (no device) count as one device value.
- `users_email_lower_chk`, `users_active_has_password_chk`, `users_branch_manager_chk`, `organizations_type_chk`, `organizations_status_chk`, `users_status_chk`, `one_time_tokens_purpose_chk`, `audit_logs_outcome_chk` (Phase 3) and one `*_chk` per enumerated column of every Phase 5 table.
- `model_versions_clinical_chk`: a model can only be marked clinically validated with a reference to the validation.

### Indexes

Every foreign key of the Phase 5 tables has an index that starts with its first column (checked by `MigrationTest`; links to `organizations` are left out because an organisation is never deleted, so nobody looks up its children that way). The Phase 3 tables have the indexes listed in `V1`.

| Table | Index | For |
|---|---|---|
| `devices` | `(user_id, created_at DESC)`; unique `(user_id, lower(name)) WHERE status = 'ACTIVE'` | my device list; unique active names |
| `consent_records` | `(user_id, purpose, id DESC)` | the current decision |
| `biometric_records` | `(user_id, recorded_at DESC)`; `(recorded_at)`; `(device_id) WHERE device_id IS NOT NULL` | my summaries by time; the retention job; device lookups |
| `biometric_daily_summaries` | unique `(user_id, day, source)`; `(day)` | one row per day and source; expiry |
| `stress_predictions` | `(user_id, window_start DESC)`; `(model_version_id)` | latest predictions; per model |
| `wellness_recommendations` | `(user_id, created_at DESC)`; `(prediction_id)` | my recommendations |
| `notifications` | `(user_id, created_at DESC)` | my notifications |
| `reports` | `(requested_by, created_at DESC)`; scope columns | my reports |
| `model_versions` | unique `(name, version)`; unique `(name) WHERE status = 'ACTIVE'` | one active version per model |

### Audit log is append-only

Triggers `audit_logs_no_update_delete` and `audit_logs_no_truncate` raise an error for UPDATE, DELETE and TRUNCATE, **for every role including the owner** (tested). The application role additionally has no UPDATE or DELETE privilege on the table. The audit log of Phase 5 events (`DEVICE_*`, `CONSENT_*`, `BIOMETRIC_BATCH_RECEIVED`, `RETENTION_RUN`, `RETENTION_FAILED`) holds **counts and ids, never a measured value** (tested).

## Row-level security

Six per-connection settings tell the database who is asking. They are set by the connection wrapper (`TenantAwareDataSource`) from the server-side `TenantContext`, never taken directly from a request:

| Setting | Meaning |
|---|---|
| `app.org` | the organisation of the signed-in person |
| `app.user` | the signed-in person (Phase 5) |
| `app.platform` | `on` only while a Super Admin runs a platform operation |
| `app.login_email` | during login: the one e-mail address being looked up |
| `app.lookup_hash` | during token use: the SHA-256 of the one token being looked up |
| `app.job` | `RETENTION` only while the retention job runs (Phase 5) |

If nothing is set, every policy fails and a query returns **no rows**.

| Table | Policies |
|---|---|
| `organizations` | own row (read/write); platform: read and update all |
| `branches`, `departments` | own organisation only, for everybody (Super Admin included) |
| `users` | own organisation; plus login lookup of exactly one e-mail (read-only). **No platform access.** |
| `refresh_tokens`, `one_time_tokens` | own organisation; plus lookup of exactly one hash (read-only) |
| `audit_logs` | read own organisation; platform reads all; insert only with `org_id` null, own, or platform |
| `devices`, `consent_records` (read, insert), `stress_predictions`, `wellness_checkins`, `user_baselines`, `wellness_recommendations`, `notifications` | **`org_id = app_org() AND user_id = app_user()`**. Nobody else: not the Org Admin, not HR, not the Super Admin, not the platform scope |
| `reports` | `requested_by = app_user()` |
| `biometric_records` | the person reads and inserts their own; the retention job reads and deletes (nothing else) |
| `biometric_daily_summaries` | the person reads their own; the retention job reads, inserts and deletes |

This is the difference between Phase 3 and Phase 5: Phase 3 separates **organisations**; Phase 5 additionally separates **people inside one organisation**. A bug in the application that forgets a filter still returns nothing, because the database filters too. The mutation check "policy opened to the whole organisation" is caught by `PersonalDataSecurityTest` (the application itself also filters by person, so this is the second of two layers).

## Privileges of the application role

Least privilege, granted in `V2` and `V5`:

| Table | Privileges |
|---|---|
| `roles`, `permissions`, `role_permissions`, `model_versions` | SELECT |
| `organizations` | SELECT, INSERT; UPDATE only of `name`, `status`, `version`, `updated_at` |
| `branches`, `departments` | SELECT, INSERT, DELETE; UPDATE only of the editable columns |
| `users` | SELECT, INSERT; UPDATE only of name, password hash, role, status, branch, department, lock and login columns - **never** `org_id`, `email`, `created_at`; **no DELETE** |
| `refresh_tokens`, `one_time_tokens` | SELECT, INSERT; UPDATE only of `used_at`, `revoked_at`, `replaced_by` / `used_at`; no DELETE |
| `audit_logs` | SELECT, INSERT |
| `devices` | SELECT, INSERT; UPDATE only of `name`, `status`, `last_seen_at`, `revoked_at`, `version`, `updated_at`; no DELETE |
| `consent_records` | SELECT, INSERT (and the triggers refuse everything else) |
| `biometric_records` | SELECT, INSERT, DELETE; **no UPDATE** - a record is never edited. The DELETE only works for the retention job (policy) |
| `biometric_daily_summaries` | SELECT, INSERT, DELETE; no UPDATE. Only the retention job can insert or delete (policy) |
| `stress_predictions` | SELECT, INSERT, DELETE; **no UPDATE** - a result is what was said at that moment. Both policies need `user_id = app_user()`, so the person can insert and delete only their own |
| `wellness_checkins` | SELECT, INSERT, DELETE; UPDATE **only** of `sleep_hours`, `sleep_quality`, `mood`, `version`, `updated_at` - never `user_id`, `org_id`, `day`, `source`, `id` or `created_at`. Every policy needs `org_id = app_org() AND user_id = app_user()` (USING and WITH CHECK) |
| `user_baselines`, `wellness_recommendations`, `notifications`, `reports` | SELECT only, until the phase that writes them |

Consequences, all covered by tests: the application cannot delete people, devices or organisations **directly**, cannot change an `org_id` or an e-mail address, cannot edit or erase audit history, cannot edit a measurement, and cannot rewrite what a person consented to.

### The one controlled exception: `erase_person(uuid)` (V8)

The application role has `EXECUTE` on one function and still no `DELETE` right on `users`, `devices` or `consent_records`. The function belongs to the migration owner (`SECURITY DEFINER`, fixed `search_path`). V9 re-creates it with one more table, `wellness_checkins` (deleted after the daily summaries and before the devices, counted as `checkins`); `StrictOwnerErasureTest` seeds a check-in and expects it to be counted and gone. It:

1. raises `42501` unless the given person IS `app_user()` (the person the connection wrapper wrote from the signed-in token, never from request data) and `app_org()` is set;
2. locks the person's row; raises `SG404` if it is not there; raises `SG409 PLATFORM_OPERATOR` for the Super Admin and `SG409 LAST_ADMIN` for the only active Org Admin of a company with other people;
3. sets the transaction-local flag `app.erasing = 'on'` (read by `app_erasing()`), which opens three narrow `DELETE` policies (own rows of `consent_records`, `biometric_records`, `biometric_daily_summaries`) and the single carve-out in the consent-log trigger (`DELETE` only while erasing; `UPDATE` and `TRUNCATE` stay blocked for everybody);
4. deletes the person's rows in foreign-key order and the person, and **fails (rolls everything back) if the person's own row could not be deleted**, because row-level security hides rows instead of raising an error;
5. if nobody is left in the organisation, renames it `Erased account`, gives it the slug `erased-<id>` and suspends it (the row stays: `audit_logs.org_id` refers to it);
6. returns the number of rows removed per table as JSON.

Why a test database with a superuser owner is not enough: a superuser ignores row-level security, so such a test could not notice a policy that wrongly blocks the function. `StrictOwnerErasureTest` therefore migrates a fresh database as an ordinary role (like a managed host) and runs the erasure through the application role there.

`audit_logs` is untouched by the function (append-only for every role).

## Retention strategy

Raw summaries are the most sensitive rows. They are kept for a limited time and then reduced to a daily summary. Settings (all optional, safe defaults):

| Setting | Environment variable | Default | Meaning |
|---|---|---|---|
| `stressguard.retention.enabled` | `STRESSGUARD_RETENTION_ENABLED` | `true` | switch the daily job off (for example on all servers but one) |
| `stressguard.retention.cron` | `STRESSGUARD_RETENTION_CRON` | `0 30 3 * * *` | when it runs (server time) |
| `stressguard.retention.raw-days` | `STRESSGUARD_RETENTION_RAW_DAYS` | `90` (minimum 7) | raw summaries older than this many whole UTC days are rolled up and deleted |
| `stressguard.retention.daily-summary-days` | `STRESSGUARD_RETENTION_DAILY_SUMMARY_DAYS` | `730` (minimum 30) | daily summaries older than this are deleted |
| `stressguard.privacy.policy-version` | `STRESSGUARD_PRIVACY_POLICY_VERSION` | `1` | the privacy notice version a consent refers to |

The defaults are ours, not legal advice. The names are checked against the real `application.yml` by `ConfigDefaultsTest`.

How a run works (`RetentionService`, one database transaction):

1. **One SQL statement** deletes the old raw rows and inserts one daily summary per person, UTC day and source from exactly the rows it deleted. Either both happen or neither: nothing is lost and nothing is counted twice. `UNAVAILABLE` gaps are deleted but not counted.
2. Daily summaries older than `daily-summary-days` are deleted.
3. The run is audited (`RETENTION_RUN`, counts only). If it fails, everything is rolled back, the failure is logged (class name only, because a message could name a person's row) and audited (`RETENTION_FAILED`), and the job fails loudly.
4. It is safe to run twice, or on two servers at once: a second run finds nothing to do.

Rules that keep the numbers honest:

- The ingestion endpoint refuses records older than the oldest day that is still raw (plus one day of margin), and refuses records for a day and source that was already rolled up. So a late record can never be added to a day that was already summarised.
- If such a row exists anyway (for example after somebody raised `raw-days`), the run **stops with an error** instead of double-counting. This is tested (`RetentionTest`).
- The job runs under its own database identity `app.job = 'RETENTION'`. Only code in `com.stressguard.biometrics` may create it (an architecture test fails if anyone else does) and the policies give it access to exactly two tables.

**Not implemented in this phase:** erasure of one person's data on request, export of one person's data, and retention for the other new tables (they are empty). These belong to Phase 8 (privacy and security hardening).

## What this schema is NOT

Said plainly so nobody builds on a wrong assumption:

- **No TimescaleDB.** The specification asks for PostgreSQL *or TimescaleDB* with a retention strategy. The data lives in plain PostgreSQL tables with indexes and the retention job above. Hypertables, compression and continuous aggregates are not used. At a device sending one summary per minute that is about 1,440 rows per person and day; nothing has been load-tested, and no claim about how many people or devices it can carry is made. Moving `biometric_records` to a hypertable later is possible because the time column and the natural key already exist.
- **No raw sensor streams.** A device sends one summary per window. Nothing like a 250 Hz signal is stored.
- **No partitioning.**
- **No data from a real device has been stored by the tests.** They use records created by the tests themselves, labelled as such.

## Roles and permissions

| Permission | SUPER_ADMIN | ORG_ADMIN | HR_MANAGER | BRANCH_MANAGER | EMPLOYEE | INDIVIDUAL |
|---|:-:|:-:|:-:|:-:|:-:|:-:|
| ORG_READ | x | x | x | x | x | x |
| ORG_UPDATE | | x | | | | |
| ORG_LIST_ALL, ORG_SUSPEND | x | | | | | |
| BRANCH_READ, DEPARTMENT_READ | | x | x | x | x | |
| BRANCH_MANAGE, DEPARTMENT_MANAGE | | x | | | | |
| USER_READ_ORG | | x | x | | | |
| USER_READ_BRANCH | | | | x | | |
| USER_CREATE, USER_UPDATE | | x | x | | | |
| USER_ROLE_ASSIGN, USER_SUSPEND | | x | | | | |
| AUDIT_READ_ORG | | x | | | | |
| AUDIT_READ_ALL | x | | | | | |
| DEVICE_MANAGE_OWN, CONSENT_MANAGE_OWN, BIOMETRIC_WRITE_OWN, BIOMETRIC_READ_OWN | | x | x | x | x | x |

The four `_OWN` permissions only ever apply to the signed-in person's own data. **No role has a permission to read another person's biometric data**, and the database policies would refuse it even if one did. The Super Admin has none of them: the platform operator has no wellness data. Group views for managers and HR are planned as aggregates only (Phase 7).

## How to inspect it

```powershell
docker compose up -d
docker exec -it stressguard-postgres psql -U stressguard_owner -d stressguard -c "\dt"
docker exec -it stressguard-postgres psql -U stressguard_owner -d stressguard -c "\d+ biometric_records"
```

Remember that the owner role of the local compose database is a PostgreSQL superuser, which **bypasses** row-level security by design. To see what the application sees, connect as the application role and set the six settings yourself, for example `SELECT set_config('app.org', '<org id>', false), set_config('app.user', '<person id>', false);`.
