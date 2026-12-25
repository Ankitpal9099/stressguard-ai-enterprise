# Database schema (Phase 3)

PostgreSQL 16. The schema is owned by Flyway migrations in `backend/src/main/resources/db/migration`. Hibernate only *validates* it (`ddl-auto=validate`). Never edit an applied migration; add a new one.

| Migration | Content |
|---|---|
| `V1__core_schema.sql` | tables, keys, constraints, audit triggers |
| `V2__row_level_security.sql` | helper functions, row-level security, privileges of the application role |
| `V3__roles_and_permissions.sql` | the six roles, 16 permissions, and their mapping |

The master prompt lists 16 tables for the finished product. **Phase 3 has the 10 tables it needs**; the rest (devices, measurements, stress results, alerts, consents, ...) arrive with the phases that use them.

## Tables

All primary keys are `uuid` (the audit log uses a `bigint` identity). All times are `timestamptz`.

### Reference data (not tenant data, read-only for the application)

| Table | Purpose |
|---|---|
| `roles` | `SUPER_ADMIN`, `ORG_ADMIN`, `BRANCH_MANAGER`, `HR_MANAGER`, `EMPLOYEE`, `INDIVIDUAL` |
| `permissions` | 16 permission codes (for example `USER_CREATE`, `AUDIT_READ_ORG`) |
| `role_permissions` | which role has which permission |

### Tenant tables (all have row-level security, enabled and forced)

| Table | Key columns and rules |
|---|---|
| `organizations` | `type` PLATFORM / COMPANY / PERSONAL; `status` ACTIVE / SUSPENDED; unique `slug`; optimistic `version` |
| `branches` | `org_id`; unique name per organisation, case-insensitive (`org_id, lower(name)`); `active` |
| `departments` | `org_id`; optional `branch_id`; unique name per organisation, case-insensitive |
| `users` | `org_id`; `email` unique **across the whole platform**, stored lower-case (check constraint); `role_code`; `status` INVITED / ACTIVE / SUSPENDED; `password_hash` (Argon2id); `failed_login_count`, `locked_until`, `password_changed_at`; `branch_id`, `department_id` |
| `refresh_tokens` | `token_hash` (SHA-256, unique) - **the token itself is never stored**; `family_id` (one login session); `expires_at`; `family_expires_at` (hard end of the session); `used_at`, `revoked_at`, `replaced_by` |
| `one_time_tokens` | activation tokens now, password reset later; `token_hash` unique; `expires_at`; `used_at` |
| `audit_logs` | `org_id` (null for events before anyone is known), `actor_user_id` (no foreign key on purpose, so history survives erasure of a person), `action`, `entity_type`, `entity_id`, `outcome` SUCCESS / FAILURE, `ip`, `user_agent`, `details` jsonb |

### Constraints that protect data

- Composite foreign keys `(id, org_id)` from users, departments and tokens to branches, departments and users. A row can never reference another organisation's row (tested directly in `DatabaseSecurityTest`).
- `users_email_lower_chk`: e-mail is lower-case.
- `users_active_has_password_chk`: an ACTIVE person must have a password hash.
- `users_branch_manager_chk`: a BRANCH_MANAGER must have a branch.
- `organizations_type_chk`, `organizations_status_chk`, `users_status_chk`, `one_time_tokens_purpose_chk`, `audit_logs_outcome_chk`.

### Audit log is append-only

Triggers `audit_logs_no_update_delete` and `audit_logs_no_truncate` raise an error for UPDATE, DELETE and TRUNCATE, **for every role including the owner** (tested). The application role additionally has no UPDATE or DELETE privilege on the table.

## Row-level security

Four per-connection settings tell the database who is asking. They are set by the connection wrapper (`TenantAwareDataSource`) from the server-side `TenantContext`, never taken directly from a request:

| Setting | Meaning |
|---|---|
| `app.org` | the organisation of the signed-in person |
| `app.platform` | `on` only while a Super Admin runs a platform operation |
| `app.login_email` | during login: the one e-mail address being looked up |
| `app.lookup_hash` | during token use: the SHA-256 of the one token being looked up |

If nothing is set, every policy fails and a query returns **no rows**.

| Table | Policies |
|---|---|
| `organizations` | own row (read/write); platform: read and update all |
| `branches`, `departments` | own organisation only, for everybody (Super Admin included) |
| `users` | own organisation; plus login lookup of exactly one e-mail (read-only). **No platform access.** |
| `refresh_tokens`, `one_time_tokens` | own organisation; plus lookup of exactly one hash (read-only) |
| `audit_logs` | read own organisation; platform reads all; insert only with `org_id` null, own, or platform |

## Privileges of the application role

Least privilege, granted in `V2`:

| Table | Privileges |
|---|---|
| `roles`, `permissions`, `role_permissions` | SELECT |
| `organizations` | SELECT, INSERT; UPDATE only of `name`, `status`, `version`, `updated_at` |
| `branches`, `departments` | SELECT, INSERT, DELETE; UPDATE only of the editable columns |
| `users` | SELECT, INSERT; UPDATE only of name, password hash, role, status, branch, department, lock and login columns - **never** `org_id`, `email`, `created_at`; **no DELETE** |
| `refresh_tokens`, `one_time_tokens` | SELECT, INSERT; UPDATE only of `used_at`, `revoked_at`, `replaced_by` / `used_at`; no DELETE |
| `audit_logs` | SELECT, INSERT |

Consequences, all covered by tests: the application cannot delete people or organisations, cannot change an `org_id` or an e-mail address, and cannot edit or erase audit history.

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

**No role has a permission to read another person's biometric data.** Group views for managers and HR are planned as aggregates only (Phase 7).

## How to inspect it

```powershell
docker compose up -d
docker exec -it stressguard-postgres psql -U stressguard_owner -d stressguard -c "\dt"
docker exec -it stressguard-postgres psql -U stressguard_owner -d stressguard -c "\d+ users"
```

Remember that the owner role of the local compose database is a PostgreSQL superuser, which **bypasses** row-level security by design. To see what the application sees, connect as the application role.
